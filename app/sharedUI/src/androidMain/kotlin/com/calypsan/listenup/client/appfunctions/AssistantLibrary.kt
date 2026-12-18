package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantQueries
import com.calypsan.listenup.client.assistant.AssistantRequests
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.StatsRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.BookProgress
import kotlinx.coroutines.flow.first

/**
 * What the assistant functions read from the listener's library: search, Continue Listening and their own stats, as
 * [AssistantQueries] reads them for every platform's assistant, told as an Android assistant is told them.
 */
internal class AssistantLibrary(
    search: SearchRepository,
    private val books: BookRepository,
    private val positions: PlaybackPositionRepository,
    private val downloads: DownloadRepository,
    home: HomeRepository,
    stats: StatsRepository,
    signIn: AssistantSignIn,
) {
    private val queries =
        AssistantQueries(search = search, books = books, home = home, stats = stats, signIn = signIn)

    /** The playable books best matching [query], best first, at most [SEARCH_LIMIT]; an empty list when none do. */
    suspend fun searchAudiobooks(query: String): List<AudiobookMatch> {
        val found = queries.search(query).valueForAssistant()
        if (found.isEmpty()) return []
        val saved = positions.observeAll().first()
        val statuses = downloads.observeAllStatuses().first()
        return found.map { book -> book.toMatch(saved[book.id], statuses[book.id.value]) }
    }

    /**
     * Up to [limit] books in progress, most recently played first, as Home's Continue Listening lists them; the limit
     * is [AssistantRequests.continueListeningLimit]'s to accept.
     */
    suspend fun continueListening(limit: Int?): List<AudiobookInProgress> {
        val inProgress = queries.continueListening(limit).valueForAssistant()
        // Each author by name from the library, not split from Home's joined line, where a name with a comma breaks.
        val authors =
            books.getBookListItems(inProgress.map { it.bookId }).associate { item ->
                item.id.value to item.authors.map { it.name }
            }
        return inProgress.map { book ->
            AudiobookInProgress(
                bookId = book.bookId,
                title = book.title,
                authors = authors[book.bookId].orEmpty(),
                progressPercent = book.progressPercent,
                remainingSeconds = book.timeRemainingMs / MS_PER_SECOND,
                isDownloaded = book.isDownloaded,
            )
        }
    }

    /** The listener's own streaks, this week's listening time and top genres, as the stats screen shows them. */
    suspend fun listeningStats(): ListeningStats {
        val week = queries.weeklyStats().valueForAssistant()
        return ListeningStats(
            currentStreakDays = week.currentStreakDays,
            longestStreakDays = week.longestStreakDays,
            totalSecondsThisWeek = week.totalSecondsThisWeek,
            topGenres = week.topGenres.map { it.genreName },
        )
    }

    /** [bookId]'s title, or null when this device doesn't have the book. */
    suspend fun titleOf(bookId: BookId): String? = books.getBookListItem(bookId.value)?.title

    companion object {
        /** The most books one search answers with. */
        const val SEARCH_LIMIT = AssistantQueries.SEARCH_LIMIT

        private const val MS_PER_SECOND = 1_000L
    }
}

private fun BookListItem.toMatch(
    position: PlaybackPosition?,
    download: BookDownloadStatus?,
): AudiobookMatch {
    val firstSeries = series.firstOrNull()
    return AudiobookMatch(
        bookId = id.value,
        title = title,
        authors = authors.map { it.name },
        series = firstSeries?.seriesName,
        seriesPosition = firstSeries?.sequenceLabel,
        progressPercent =
            BookProgress.of(position?.positionMs, duration, finishedFlag = position?.isFinished == true).wholePercent,
        isDownloaded = download is BookDownloadStatus.Completed,
    )
}

/** This progress as a whole percent, 0 for not started and 100 for finished. */
private val BookProgress.wholePercent: Int
    get() =
        when (this) {
            BookProgress.NotStarted -> 0
            is BookProgress.InProgress -> percent
            BookProgress.Finished -> 100
        }
