package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.errorOrNull
import com.calypsan.listenup.api.result.getOrElse
import com.calypsan.listenup.client.core.resultWithin
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.StartProgress
import com.calypsan.listenup.client.playback.PlayerSessionState
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The assistant's requests for a caller that reads plain values: iOS's App Intents, across Swift Export, where an
 * [AppResult] can't be awaited. Each request is the one every platform's assistant makes ([AssistantQueries],
 * [AssistantShelving], [AssistantPlayerCommands], and [PlaybackStarter] for a book's start), so iOS refuses exactly what
 * Android refuses; each answer carries what was asked for, or the [AppError] that refused it, whose message is written
 * for the person listening. A call that waits (a book's start, the player's restore) waits at most one
 * [AssistantDeadline], as Android's do.
 */
class AssistantIntents(
    private val queries: AssistantQueries,
    private val shelving: AssistantShelving,
    private val commands: AssistantPlayerCommands,
    private val starter: PlaybackStarter,
    private val signIn: AssistantSignIn,
    private val books: BookRepository,
    private val names: PlayedName,
    private val inbox: InboxRepository,
    private val playerState: StateFlow<PlayerSessionState>,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    /**
     * Play [bookId] from where the listener left it, answered once it plays or when the call's time runs out with it
     * still on its way, which plays once ready ([AssistantStart.isStillStarting]); else why it can't: a book this
     * device doesn't have, one held for review, or no one signed in.
     */
    suspend fun playBook(bookId: String): AssistantStart {
        val deadline = AssistantDeadline(timeSource)
        val book = AssistantRequests.bookId(bookId).getOrElse { return it.refusedStart() }
        signIn.signedInWithin(deadline).errorOrNull()?.let { return it.refusedStart() }
        return starter.playAndReport(book, deadline.left).toStart()
    }

    /**
     * Resume listening: the loaded book, else the latest book in progress, started and answered as [playBook] answers;
     * no book when there is nothing to resume.
     */
    suspend fun resume(): AssistantStart {
        val deadline = AssistantDeadline(timeSource)
        signIn.signedInWithin(deadline).errorOrNull()?.let { return it.refusedStart() }
        return starter.resumeAndReport(deadline.left).toStart()
    }

    /**
     * The books [bookIds] name that this device has and may play, in that order: one held for review, or gone since
     * it was chosen, is left out. What a shortcut kept by id is found again as.
     */
    suspend fun playableBooks(bookIds: List<String>): List<BookListItem> {
        val held = inbox.observeHeldBookIds().first()
        val byId = books.observeBookListItems(bookIds).first().associateBy { it.id.value }
        return bookIds.mapNotNull(byId::get).filterNot { it.id in held }
    }

    /** The playable books best matching [query], best first. */
    suspend fun searchBooks(query: String): AssistantBookList = queries.search(query).toBookList()

    /** Up to [limit] books in progress (5 when null), most recently played first, as Continue Listening lists them. */
    suspend fun continueListening(limit: Int?): AssistantBooksInProgress =
        when (val inProgress = queries.continueListening(limit)) {
            is AppResult.Failure -> {
                AssistantBooksInProgress(books = [], names = [], refusal = inProgress.error)
            }

            is AppResult.Success -> {
                val byId = books.getBookListItems(inProgress.data.map { it.bookId }).associateBy { it.id.value }
                val here = inProgress.data.filter { it.bookId in byId }
                AssistantBooksInProgress(
                    books = here.mapNotNull { byId[it.bookId] },
                    names = here.map { it.shownTitle },
                    refusal = null,
                )
            }
        }

    /** The listener's own week: streaks, listening time and top genres. */
    suspend fun listeningStats(): AssistantWeek =
        when (val week = queries.weeklyStats()) {
            is AppResult.Failure -> AssistantWeek(stats = null, refusal = week.error)
            is AppResult.Success -> AssistantWeek(stats = week.data, refusal = null)
        }

    /** The listener's own shelves, most recently changed first; never a collection. */
    suspend fun myShelves(): AssistantShelfList =
        when (val shelves = shelving.myShelves()) {
            is AppResult.Failure -> AssistantShelfList(shelves = [], refusal = shelves.error)
            is AppResult.Success -> AssistantShelfList(shelves = shelves.data, refusal = null)
        }

    /** Put [bookId] on [shelfId], one of the listener's own shelves. */
    suspend fun addToShelf(
        bookId: String,
        shelfId: String,
    ): AssistantShelfAddition =
        when (val shelved = shelving.addToShelf(bookId, shelfId)) {
            is AppResult.Failure -> {
                AssistantShelfAddition(shelf = null, wasAlreadyOnShelf = false, refusal = shelved.error)
            }

            is AppResult.Success -> {
                AssistantShelfAddition(
                    shelf = shelved.data.shelf,
                    wasAlreadyOnShelf = shelved.data.wasAlreadyOnShelf,
                    refusal = null,
                )
            }
        }

    /**
     * Start the sleep timer for [minutes], or until the current chapter ends ([untilEndOfChapter]), on the book in
     * ListenUp's player: answered with that book, else why it isn't set. iOS's intent resumes the latest book when
     * none is loaded; [resumedBookId] names that book, and the timer waits until the player holds it, so it never
     * lands on the book the player held before. The wait and the player's restore share one [AssistantDeadline]: once
     * it passes, the timer is refused, as still starting ([PlaybackError.StillStarting]) when a book was resumed for
     * it, else as having nothing loaded to time.
     */
    suspend fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean,
        resumedBookId: String?,
    ): AssistantPlayerChange {
        val deadline = AssistantDeadline(timeSource)
        if (resumedBookId != null) {
            val _ =
                withTimeoutOrNull(deadline.left) {
                    playerState.first { it is PlayerSessionState.Loaded && it.bookId.value == resumedBookId }
                }
        }
        val set =
            resultWithin(deadline.left) { commands.setSleepTimer(minutes, untilEndOfChapter) }
                ?: AppResult.Failure(timedOut(resumedBookId))
        return when (set) {
            is AppResult.Failure -> set.error.refusedChange()
            is AppResult.Success -> set.data.book.changed()
        }
    }

    /** Why a sleep timer whose call ran out of time wasn't set: the [resumedBookId] still on its way, or nothing. */
    private fun timedOut(resumedBookId: String?): PlaybackError =
        if (resumedBookId != null) {
            PlaybackError.StillStarting(debugInfo = "book $resumedBookId not taken up by the player in time")
        } else {
            PlaybackError.NothingLoaded(debugInfo = "the player wasn't restored in time")
        }

    /** Play the book in ListenUp's player at [speed]: answered with that book, else why it doesn't. */
    suspend fun setPlaybackSpeed(speed: Float): AssistantPlayerChange =
        when (val change = commands.setPlaybackSpeed(speed)) {
            is AppResult.Failure -> change.error.refusedChange()
            is AppResult.Success -> change.data.book.changed()
        }

    /** Move the book in ListenUp's player to the start of the chapter the app shows as [chapterNumber]. */
    suspend fun goToChapter(chapterNumber: Int): AssistantChapterMove =
        when (val move = commands.goToChapter(chapterNumber)) {
            is AppResult.Failure -> {
                AssistantChapterMove(chapter = null, bookTitle = null, refusal = move.error)
            }

            is AppResult.Success -> {
                AssistantChapterMove(chapter = move.data.chapter, bookTitle = move.data.book.title, refusal = null)
            }
        }

    private suspend fun AppResult<StartProgress?>.toStart(): AssistantStart =
        when (this) {
            is AppResult.Failure -> {
                error.refusedStart()
            }

            is AppResult.Success -> {
                val book = data?.bookId
                AssistantStart(
                    bookId = book?.value,
                    bookTitle = book?.let { names.of(it) },
                    isStillStarting = data is StartProgress.StillStarting,
                    refusal = null,
                )
            }
        }

    private fun AppError.refusedStart() =
        AssistantStart(bookId = null, bookTitle = null, isStillStarting = false, refusal = this)

    private fun AppResult<List<BookListItem>>.toBookList(): AssistantBookList =
        when (this) {
            is AppResult.Failure -> AssistantBookList(books = [], refusal = error)
            is AppResult.Success -> AssistantBookList(books = data, refusal = null)
        }
}

/**
 * The book an assistant started ([AssistantIntents.playBook], [AssistantIntents.resume]), none when there was nothing
 * to resume, or the [refusal].
 */
data class AssistantStart(
    /** The book started, or null when there was nothing to resume or it was refused. */
    val bookId: String?,
    /** What that book goes by, the story of it that plays or its title; null when there is no book or it has no title. */
    val bookTitle: String?,
    /** Whether the book was still loading when the call's time ran out: it plays once ready, and nothing called it off. */
    val isStillStarting: Boolean,
    /** Why no book started, or null when one did or there was nothing to resume. */
    val refusal: AppError?,
)

/** Books an assistant asked for ([AssistantIntents]), or the [refusal] that stopped the request. */
data class AssistantBookList(
    /** The books, in the order asked for; empty when refused. */
    val books: List<BookListItem>,
    /** Why the request was refused, or null when it was answered. */
    val refusal: AppError?,
)

/** The books in progress an assistant asked for ([AssistantIntents.continueListening]), or the [refusal]. */
data class AssistantBooksInProgress(
    /** The books, most recently played first; empty when refused. */
    val books: List<BookListItem>,
    /** What each of [books] goes by, in their order: the story of it that Play goes on with, or its title. */
    val names: List<String>,
    /** Why the request was refused, or null when it was answered. */
    val refusal: AppError?,
)

/** The listener's week an assistant asked for ([AssistantIntents.listeningStats]), or the [refusal]. */
data class AssistantWeek(
    /** The week, or null when refused. */
    val stats: WeeklyStats?,
    /** Why the request was refused, or null when it was answered. */
    val refusal: AppError?,
)

/** The listener's own shelves an assistant asked for ([AssistantIntents.myShelves]), or the [refusal]. */
data class AssistantShelfList(
    /** The shelves, most recently changed first; empty when refused. */
    val shelves: List<Shelf>,
    /** Why the request was refused, or null when it was answered. */
    val refusal: AppError?,
)

/** A book an assistant put on a shelf ([AssistantIntents.addToShelf]), or the [refusal]. */
data class AssistantShelfAddition(
    /** The shelf the book is on, or null when refused. */
    val shelf: Shelf?,
    /** Whether the book was already on the shelf, so nothing changed. */
    val wasAlreadyOnShelf: Boolean,
    /** Why the request was refused, or null when the book is on the shelf. */
    val refusal: AppError?,
)

/**
 * A change an assistant made to the book in ListenUp's player ([AssistantIntents.setSleepTimer],
 * [AssistantIntents.setPlaybackSpeed]), named so the answer says which book it was, or the [refusal].
 */
data class AssistantPlayerChange(
    /** The book changed, or null when refused. */
    val bookId: String?,
    /** What that book goes by, the story of it that is loaded or its title; null when refused or this device has none. */
    val bookTitle: String?,
    /** Why nothing changed, or null when the book changed. */
    val refusal: AppError?,
)

private fun CommandedBook.changed(): AssistantPlayerChange =
    AssistantPlayerChange(bookId = bookId.value, bookTitle = title, refusal = null)

private fun AppError.refusedChange(): AssistantPlayerChange =
    AssistantPlayerChange(bookId = null, bookTitle = null, refusal = this)

/** The chapter an assistant moved to ([AssistantIntents.goToChapter]), or the [refusal]. */
data class AssistantChapterMove(
    /** The chapter moved to, or null when refused. */
    val chapter: ValidatedChapter?,
    /** What the book moved goes by, the story of it that is loaded or its title; null when refused or there is none. */
    val bookTitle: String?,
    /** Why the request was refused, or null when the playhead moved. */
    val refusal: AppError?,
)
