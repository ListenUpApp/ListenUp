@file:OptIn(ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.result.valueOrNull
import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkDao
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.RecentBooks
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull

/**
 * [RecentBooks] that reads [HomeRepository.getContinueListening] when the answer can have changed, and not at every
 * place the player saves. What is loaded says so by itself, and so does a book that arrives or goes. Only once a
 * reading order has a part of a book do the places themselves count too, without how far they are.
 */
internal class RecentBooksImpl(
    private val playerStates: Flow<PlayerSessionState>,
    private val homeRepository: HomeRepository,
    private val bookRepository: BookRepository,
    private val bookDao: BookDao,
    private val positionDao: PlaybackPositionDao,
    private val partDao: ReadingOrderPartDao,
    private val partMarkDao: ReadingOrderPartMarkDao,
) : RecentBooks {
    override fun observe(limit: Int): Flow<List<ContinueListeningBook>> =
        changes()
            .flatMapLatest { booksHere() }
            .flatMapLatest { booksWithTheirLooks(limit) }
            .distinctUntilChangedBy { books -> books.map { it.shownTitle to it.looks() } }
            .resubscribeOnFailure("recentBooks")

    /** Another value whenever something else is played, or a part of a book is edited or over. */
    private fun changes(): Flow<Any?> =
        partDao
            .observeLive()
            .map { parts -> parts.map { [it.id, it.name, it.firstStartMs, it.endMs] } }
            .distinctUntilChanged()
            .flatMapLatest { parts ->
                if (parts.isEmpty()) {
                    playerStates.map { (it as? PlayerSessionState.Loaded)?.bookId }
                } else {
                    combine(leftAs(), partMarkDao.observeLive(), playerStates.map(::loadedAndOver)) {
                        places,
                        marks,
                        loaded,
                        ->
                        [parts, places, marks, loaded]
                    }
                }
            }.distinctUntilChanged()

    /** What the listener left each book as, most recent first. */
    private fun leftAs(): Flow<List<Any>> =
        positionDao
            .observeContinueListeningCandidates()
            .map { places -> places.map { Triple(it.bookId, it.readingOrderEntryId, it.isFinished) } }
            .distinctUntilChanged()

    private fun loadedAndOver(state: PlayerSessionState): Any? =
        (state as? PlayerSessionState.Loaded)?.let { it.bookId to (it.phase == PlayerPhase.Finished) }

    /** Which of the books with a place are in the library: a place outlives its book, so it can't say. */
    private fun booksHere(): Flow<Set<BookId>> =
        flow { emitAll(bookDao.observeLiveAmong(positionDao.booksWithAPlace())) }
            .map { it.toSet() }
            .distinctUntilChanged()

    /** The books now, and again when one of them is called something else or gets its cover. None after a failed read. */
    private fun booksWithTheirLooks(limit: Int): Flow<List<ContinueListeningBook>> =
        flow {
            var shown = read(limit) ?: return@flow
            emit(shown)
            val ids = shown.map { it.bookId }
            val looks =
                if (ids.isEmpty()) {
                    flowOf([])
                } else {
                    bookRepository.observeBookListItems(ids).map { books ->
                        books.map { BookLooks(it.id.value, it.title, CoverLooks(it.coverPath, it.coverHash)) }
                    }
                }
            emitAll(
                looks
                    .map { books -> books.toSet() }
                    .distinctUntilChanged()
                    .filter { now -> now != shown.mapTo(HashSet()) { book -> book.looks() } }
                    .mapNotNull { read(limit)?.also { books -> shown = books } },
            )
        }

    private suspend fun read(limit: Int): List<ContinueListeningBook>? =
        homeRepository.getContinueListening(limit).valueOrNull()

    private fun ContinueListeningBook.looks() = BookLooks(bookId, title, CoverLooks(coverPath, coverHash))
}

/** What a list outside the app shows of a book. */
private data class BookLooks(
    val bookId: String,
    val title: String,
    val cover: CoverLooks,
)

/** Which cover a book has, and where it is on this device, once it is. */
private data class CoverLooks(
    val path: String?,
    val hash: String?,
)
