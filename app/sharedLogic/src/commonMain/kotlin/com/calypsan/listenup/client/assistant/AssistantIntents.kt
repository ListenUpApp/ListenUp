package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.errorOrNull
import com.calypsan.listenup.client.domain.WeeklyStats
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.playback.PlayerSessionState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The assistant's requests for a caller that reads plain values: iOS's App Intents, across Swift Export, where an
 * [AppResult] can't be awaited. Each request is the one every platform's assistant makes ([AssistantQueries],
 * [AssistantShelving], [AssistantPlayerCommands]), so iOS refuses exactly what Android refuses; each answer carries
 * what was asked for, or the [AppError] that refused it, whose message is written for the person listening.
 */
class AssistantIntents(
    private val queries: AssistantQueries,
    private val shelving: AssistantShelving,
    private val commands: AssistantPlayerCommands,
    private val books: BookRepository,
    private val playerState: StateFlow<PlayerSessionState>,
    private val takeUpBound: Duration = TAKE_UP_BOUND,
) {
    /** The playable books best matching [query], best first. */
    suspend fun searchBooks(query: String): AssistantBookList = queries.search(query).toBookList()

    /** Up to [limit] books in progress (5 when null), most recently played first, as Continue Listening lists them. */
    suspend fun continueListening(limit: Int?): AssistantBookList =
        when (val inProgress = queries.continueListening(limit)) {
            is AppResult.Failure -> {
                AssistantBookList(books = [], refusal = inProgress.error)
            }

            is AppResult.Success -> {
                val byId = books.getBookListItems(inProgress.data.map { it.bookId }).associateBy { it.id.value }
                AssistantBookList(books = inProgress.data.mapNotNull { byId[it.bookId] }, refusal = null)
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
     * Start the sleep timer for [minutes], or until the current chapter ends ([untilEndOfChapter]); null when it is
     * set, else why it isn't. A book a moment ago resumed for the timer (iOS's intent resumes the latest book when none
     * is loaded) is waited for, at most [takeUpBound], until the player has taken it up.
     */
    suspend fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean,
    ): AppError? {
        val _ = withTimeoutOrNull(takeUpBound) { playerState.first { it is PlayerSessionState.Loaded } }
        return commands.setSleepTimer(minutes, untilEndOfChapter).errorOrNull()
    }

    /** Play the loaded book at [speed]; null when it plays at it, else why it doesn't. */
    suspend fun setPlaybackSpeed(speed: Float): AppError? = commands.setPlaybackSpeed(speed).errorOrNull()

    /** Move to the start of chapter [chapterNumber], counted from 1, of the loaded book. */
    suspend fun goToChapter(chapterNumber: Int): AssistantChapterMove =
        when (val move = commands.goToChapter(chapterNumber)) {
            is AppResult.Failure -> AssistantChapterMove(chapter = null, refusal = move.error)
            is AppResult.Success -> AssistantChapterMove(chapter = move.data, refusal = null)
        }

    private fun AppResult<List<BookListItem>>.toBookList(): AssistantBookList =
        when (this) {
            is AppResult.Failure -> AssistantBookList(books = [], refusal = error)
            is AppResult.Success -> AssistantBookList(books = data, refusal = null)
        }

    private companion object {
        /** How long a just-resumed book takes to be the player's: one pass of the player's own state. */
        val TAKE_UP_BOUND = 2.seconds
    }
}

/** Books an assistant asked for ([AssistantIntents]), or the [refusal] that stopped the request. */
data class AssistantBookList(
    /** The books, in the order asked for; empty when refused. */
    val books: List<BookListItem>,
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

/** The chapter an assistant moved to ([AssistantIntents.goToChapter]), or the [refusal]. */
data class AssistantChapterMove(
    /** The chapter moved to, or null when refused. */
    val chapter: ValidatedChapter?,
    /** Why the request was refused, or null when the playhead moved. */
    val refusal: AppError?,
)
