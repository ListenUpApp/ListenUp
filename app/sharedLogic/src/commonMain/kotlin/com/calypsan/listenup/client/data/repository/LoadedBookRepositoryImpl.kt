package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookStore
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.playback.EnginePhase
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.playback.PlayingParts
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val logger = KotlinLogging.logger {}

/**
 * [LoadedBookRepository] over a device-local [LoadedBookStore]. The persisted id is read once, lazily, under
 * a lock; until then [observe] says [LoadedBook.Restoring]. A loaded book whose Room row is gone reads as
 * [LoadedBook.NothingLoaded] (the session clears the key when it sees the same thing).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class LoadedBookRepositoryImpl(
    private val store: LoadedBookStore,
    private val bookRepository: BookRepository,
    private val positionRepository: PlaybackPositionRepository,
    private val homeRepository: HomeRepository,
    private val engine: PlayerEngine,
    private val parts: PlayingParts,
    private val partsOnRecord: PartsOnRecord,
) : LoadedBookRepository {
    /** Whether the persisted id has been read from [store] yet, and what it was. */
    private sealed interface Persisted {
        /** Not read yet: [observe] says [LoadedBook.Restoring]. */
        data object Unread : Persisted

        /** Read; [bookId] is null when nothing is loaded. */
        data class Read(
            val bookId: BookId?,
        ) : Persisted
    }

    private val persisted = MutableStateFlow<Persisted>(Persisted.Unread)
    private val readLock = Mutex()

    /** Reads the persisted id once; callers that only need the read to have happened drop the id. */
    @IgnorableReturnValue
    private suspend fun ensureRead(): BookId? {
        (persisted.value as? Persisted.Read)?.let { return it.bookId }
        return readLock.withLock {
            (persisted.value as? Persisted.Read)?.bookId
                ?: readStoreOrNothing().also { bookId ->
                    if (bookId != null) restorePart(bookId)
                    persisted.value = Persisted.Read(bookId)
                }
        }
    }

    /** A store that cannot be read (a locked keystore) means nothing is loaded, not Restoring forever. */
    private suspend fun readStoreOrNothing(): BookId? =
        try {
            readOrSeed()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Could not read the loaded book; starting with nothing loaded" }
            null
        }

    /**
     * The persisted id as a launch should restore it. Two cases fall back to the first book on Continue Listening,
     * so a book already finished is never brought back:
     *
     * - The first read after the upgrade that introduced the key: an install from before it has none, and its
     *   listener expects the book they were on to still be there (the bar, the system's resume card). The flag
     *   is what keeps a later Close book closed — it is set whatever the seed finds, and never cleared.
     * - A remembered book that is finished, or that was left at the end of a part of it: finishing keeps a book loaded
     *   for the rest of the session ("Listen again"), but the next launch moves on to what is in progress, or to
     *   nothing.
     *
     * A history that cannot be read loads nothing now and leaves the decision to the next launch.
     */
    private suspend fun readOrSeed(): BookId? {
        val stored = store.readLoadedBookId()?.let(::BookId)
        val needsSeed = !store.readLoadedBookMigrated()
        if (stored != null && !isOver(stored)) {
            if (needsSeed) store.saveLoadedBookMigrated()
            return stored
        }
        // Nothing remembered after the seed has run: the listener closed the book, and it stays closed.
        if (stored == null && !needsSeed) return null
        val next =
            when (val resume = homeRepository.getContinueListening(limit = 1)) {
                is AppResult.Failure -> {
                    logger.warn { "Could not read Continue Listening to choose the loaded book: ${resume.error.code}" }
                    return null
                }

                is AppResult.Success -> {
                    resume.data.firstOrNull()?.let { BookId(it.bookId) }
                }
            }
        if (next != stored) store.saveLoadedBookId(next?.value)
        if (needsSeed) store.saveLoadedBookMigrated()
        return next
    }

    /**
     * The part [bookId] was left in, if it is still in a reading order. One of a finished book may be under way: the
     * finish is the book's, not the part's.
     */
    private suspend fun partLeft(bookId: BookId): PlayingPart? {
        val place = (positionRepository.get(bookId) as? AppResult.Success)?.data ?: return null
        val entryId = place.readingOrderEntryId?.let(::ReadingOrderEntryId) ?: return null
        return partsOnRecord.find(entryId)?.copy(chosenAtMs = place.effectiveLastPlayedAtMs)
    }

    /** Shows the part [bookId] was left in from the start. A part that can't be read leaves the book, as the store does. */
    private suspend fun restorePart(bookId: BookId) {
        try {
            partLeft(bookId)?.let(parts::restore)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Could not read the part ${bookId.value} was left in; restoring the book" }
        }
    }

    /**
     * Whether nothing is left to go on with in [bookId] as it was left: in a part, whether that has ended, and else
     * whether its position row says it is finished. What cannot be read counts as not over.
     */
    private suspend fun isOver(bookId: BookId): Boolean {
        val place = (positionRepository.get(bookId) as? AppResult.Success)?.data ?: return false
        return try {
            val part = partLeft(bookId) ?: return place.isFinished
            part.mayHaveEndedAt(place.positionMs) && partsOnRecord.isFinished(part)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Could not read the part ${bookId.value} was left in; going by the book" }
            place.isFinished
        }
    }

    override suspend fun loadedBookId(): BookId? = ensureRead()

    override fun observeLoadedBookId(): Flow<BookId?> =
        persisted
            .onStart { ensureRead() }
            .filterIsInstance<Persisted.Read>()
            .map { it.bookId }
            .distinctUntilChanged()
            .resubscribeOnFailure("loadedBooks.observeLoadedBookId")

    override suspend fun setLoaded(bookId: BookId) {
        if (ensureRead() == bookId) return
        store.saveLoadedBookId(bookId.value)
        persisted.value = Persisted.Read(bookId)
    }

    override suspend fun clear() {
        ensureRead()
        store.saveLoadedBookId(null)
        persisted.value = Persisted.Read(null)
    }

    override fun observe(): Flow<LoadedBook> =
        flow {
            // Restoring is said before the first read, however fast it is, so Home never mistakes a not-yet-read
            // id for "nothing loaded".
            if (persisted.value == Persisted.Unread) emit(LoadedBook.Restoring)
            ensureRead()
            emitAll(
                persisted.flatMapLatest { state ->
                    when (state) {
                        Persisted.Unread -> flowOf(LoadedBook.Restoring)
                        is Persisted.Read -> state.bookId?.let(::observeLoaded) ?: flowOf(LoadedBook.NothingLoaded)
                    }
                },
            )
        }.distinctUntilChanged()

    private fun observeLoaded(bookId: BookId): Flow<LoadedBook> =
        combine(
            flow = bookRepository.observeBookExists(bookId.value).distinctUntilChanged(),
            flow2 = engine.loadedBookId,
            flow3 = engine.phase,
            flow4 = positionRepository.observe(bookId).map { it?.isFinished == true }.distinctUntilChanged(),
            flow5 = parts.loaded,
        ) { rowExists, engineBook, phase, isFinished, part ->
            if (!rowExists) {
                LoadedBook.NothingLoaded
            } else {
                LoadedBook.Loaded(
                    bookId = bookId.value,
                    isPlaying = engineBook == bookId && phase == EnginePhase.PLAYING,
                    isFinished = isFinished,
                    part = part?.takeIf { it.bookId == bookId }?.entryId,
                )
            }
        }
}
