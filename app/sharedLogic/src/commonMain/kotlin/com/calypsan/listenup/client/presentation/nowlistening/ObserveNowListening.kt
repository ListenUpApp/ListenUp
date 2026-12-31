package com.calypsan.listenup.client.presentation.nowlistening

import com.calypsan.listenup.client.domain.chapter.ChapterNumbering
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.signedInUserId
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.playback.LoadedBookPlayhead
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.chapterInfoAt
import com.calypsan.listenup.client.presentation.player.ChapterName
import com.calypsan.listenup.client.presentation.player.ChapterNaming
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.BookProgress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold

/** The shown book, and the rows after it. */
private const val BOOKS_READ = NowListening.MAX_UP_NEXT + 1

/**
 * The home-screen widgets' one source: the book in the player, else the first on Continue Listening, as Resume picks it.
 *
 * It says nothing until it is known who is signed in and which book is loaded, so a widget never flashes "Sign in" or
 * "Start a book" at launch. Held books are never shown, and a finished one only while it plays. A revoked or deleted
 * book is shown for as long as the player keeps it: downloaded and partway through, it plays on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveNowListening internal constructor(
    private val authStates: Flow<AuthState>,
    private val playerStates: Flow<PlayerSessionState>,
    private val playhead: LoadedBookPlayhead,
    private val homeRepository: HomeRepository,
    private val bookRepository: BookRepository,
    private val positionRepository: PlaybackPositionRepository,
    private val inboxRepository: InboxRepository,
) {
    /** What to show now, then each change a widget would draw: at most one a minute for time passing alone. */
    operator fun invoke(): Flow<NowListening> =
        authStates
            .signedInUserId()
            .flatMapLatest { listener -> if (listener == null) flowOf(NowListening.SignedOut) else listening() }
            .distinctUntilChanged { old, new -> old.drawsLike(new) }
            .resubscribeOnFailure("nowListening")

    private fun listening(): Flow<NowListening> =
        combine(loadedBook(), continueListening()) { loaded, inProgress ->
            Choice(
                bookId = loaded?.bookId ?: inProgress.firstOrNull()?.bookId,
                isPlaying = loaded?.isPlaying == true,
                inProgress = inProgress,
            )
        }.distinctUntilChanged().flatMapLatest { choice ->
            val id = choice.bookId ?: return@flatMapLatest flowOf(NowListening.NothingPlayed)
            place(id).filterNotNull().map { it.toListening(choice) }
        }

    /** The player's book while a widget may show it, else null. */
    private fun loadedBook(): Flow<Loaded?> =
        playerStates
            .filterNot { it is PlayerSessionState.Restoring }
            .runningFold<PlayerSessionState, Loaded?>(null) { last, state -> state.toLoaded(last) }
            // The fold says its starting value first, which is no answer from the player.
            .drop(1)
            .distinctUntilChanged()
            .flatMapLatest { loaded ->
                if (loaded == null) return@flatMapLatest flowOf(null)
                combine(place(loaded.bookId), inboxRepository.observeHeldBookIds()) { place, held ->
                    loaded.takeIf {
                        place != null && BookId(loaded.bookId) !in held && (loaded.isPlaying || !place.wasFinished)
                    }
                }
            }.distinctUntilChanged()

    private fun continueListening(): Flow<List<ContinueListeningBook>> =
        homeRepository
            .observeContinueListening(BOOKS_READ)
            .map { items -> items.filterIsInstance<ContinueListeningItem.Ready>().map { it.book } }
            .distinctUntilChanged()

    /**
     * Where the listener is in [bookId], live while the player holds it; null when this device has no such book, or it is
     * held. A deleted one still has a place: whether it may play on is the player's to say, and Continue Listening has
     * left it out already.
     */
    private fun place(bookId: String): Flow<Place?> =
        combine(
            flow = bookRepository.observeBookListItemsWithDeleted([bookId]),
            flow2 = bookRepository.observeChapters(bookId).map { it to ChapterNumbers.of(it) },
            flow3 = positionRepository.observe(BookId(bookId)),
            flow4 =
                playhead.playhead
                    .map { live -> live?.takeIf { it.bookId.value == bookId }?.positionMs }
                    .distinctUntilChanged(),
        ) { books, [chapters, numbers], saved, livePositionMs ->
            books.firstOrNull()?.let { book ->
                Place(
                    book = book,
                    chapters = chapters,
                    numbers = numbers,
                    saved = saved,
                    livePositionMs = livePositionMs,
                )
            }
        }
}

/** The player's book and whether it is playing. */
private data class Loaded(
    val bookId: String,
    val isPlaying: Boolean,
)

/** Which book to show, and what it was chosen from. */
private data class Choice(
    val bookId: String?,
    val isPlaying: Boolean,
    val inProgress: List<ContinueListeningBook>,
)

/** A stall keeps [last]'s answer for the same book, so the glyph does not flicker on a seek or a slow stream. */
private fun PlayerSessionState.toLoaded(last: Loaded?): Loaded? =
    when (this) {
        PlayerSessionState.Restoring, PlayerSessionState.NothingLoaded -> {
            null
        }

        is PlayerSessionState.Loaded -> {
            val wasPlaying = last?.bookId == bookId.value && last.isPlaying
            phase.isPlaying(wasPlaying)?.let { Loaded(bookId.value, it) }
        }
    }

/** Whether this phase plays, or null for a book that left the library and is only loaded to say so. */
private fun PlayerPhase.isPlaying(wasPlaying: Boolean): Boolean? =
    when (this) {
        PlayerPhase.Playing, PlayerPhase.SleepFading -> true
        PlayerPhase.Preparing, PlayerPhase.Buffering, PlayerPhase.Reconnecting -> wasPlaying
        PlayerPhase.Restored, PlayerPhase.Paused, PlayerPhase.Finished, is PlayerPhase.Failed -> false
        is PlayerPhase.Unavailable -> if (reason is PlaybackError.NoLongerAvailable) null else false
    }

/** A book and the listener's place in it. */
private class Place(
    private val book: BookListItem,
    private val chapters: List<Chapter>,
    private val numbers: ChapterNumbering,
    private val saved: PlaybackPosition?,
    livePositionMs: Long?,
) {
    private val positionMs: Long = livePositionMs ?: saved?.positionMs ?: 0L

    val wasFinished: Boolean
        get() = BookProgress.of(positionMs, book.duration, saved?.isFinished == true) is BookProgress.Finished

    fun toListening(choice: Choice): NowListening.Listening {
        // A finished book shown here is playing again, so where the audio is counts, not the flag.
        val progress = BookProgress.of(positionMs, book.duration, finishedFlag = false)
        return NowListening.Listening(
            book =
                NowListeningBook(
                    bookId = book.id.value,
                    title = book.title,
                    authorNames = book.authorNames,
                    coverPath = book.coverPath,
                    coverHash = book.coverHash,
                    progress =
                        when (progress) {
                            BookProgress.NotStarted -> 0f
                            is BookProgress.InProgress -> progress.fraction
                            BookProgress.Finished -> 1f
                        },
                    timeLeftMs =
                        when (progress) {
                            BookProgress.NotStarted -> book.duration
                            is BookProgress.InProgress -> progress.remainingMs
                            BookProgress.Finished -> 0L
                        },
                ),
            chapter = chapterName(),
            isPlaying = choice.isPlaying,
            upNext =
                choice.inProgress
                    .filter { it.bookId != book.id.value }
                    .take(NowListening.MAX_UP_NEXT)
                    .map { it.toNowListeningBook() },
        )
    }

    private fun chapterName(): ChapterName? =
        chapterInfoAt(
            positionMs = positionMs,
            chapters = chapters,
            numbers = numbers,
            totalDurationMs = book.duration,
        )?.let { info ->
            ChapterNaming.of(info.title, number = info.number, isWholeBook = false)
        }
}
