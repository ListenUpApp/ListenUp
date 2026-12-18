package com.calypsan.listenup.client.appfunctions

import androidx.appfunctions.AppFunctionInvalidArgumentException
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
 * What the assistant functions read from the listener's library: search, Continue Listening and their own stats.
 * Only what this device holds for the signed-in listener, and never a book held for review.
 */
internal class AssistantLibrary(
    private val search: SearchRepository,
    private val books: BookRepository,
    private val positions: PlaybackPositionRepository,
    private val downloads: DownloadRepository,
    private val home: HomeRepository,
    private val stats: StatsRepository,
) {
    /** The playable books best matching [query], best first, at most [SEARCH_LIMIT]; an empty list when none do. */
    suspend fun searchAudiobooks(query: String): List<AudiobookMatch> {
        if (query.isBlank()) throw AppFunctionInvalidArgumentException("A search needs some words to look for.")
        // The playable search leaves held books out inside the index query, so they never take a place in the limit.
        val hits = search.searchPlayableBooks(query.trim(), SEARCH_LIMIT)
        if (hits.isEmpty()) return []
        val byId = books.getBookListItems(hits.map { it.id }).associateBy { it.id.value }
        val saved = positions.observeAll().first()
        val statuses = downloads.observeAllStatuses().first()
        return hits.mapNotNull { hit ->
            byId[hit.id]?.let { book -> book.toMatch(saved[book.id], statuses[book.id.value]) }
        }
    }

    /**
     * Up to [limit] books in progress, most recently played first, as Home's Continue Listening lists them;
     * [DEFAULT_CONTINUE_LIMIT] when [limit] is not given, and an invalid argument outside 1 to [MAX_CONTINUE_LIMIT].
     */
    suspend fun continueListening(limit: Int?): List<AudiobookInProgress> {
        val count = limit ?: DEFAULT_CONTINUE_LIMIT
        if (count !in 1..MAX_CONTINUE_LIMIT) {
            throw AppFunctionInvalidArgumentException("The limit must be from 1 to $MAX_CONTINUE_LIMIT.")
        }
        return home.getContinueListening(count).valueForAssistant().map { book ->
            AudiobookInProgress(
                bookId = book.bookId,
                title = book.title,
                authors = book.authorNames,
                progressPercent = book.progressPercent,
                remainingSeconds = book.timeRemainingMs / MS_PER_SECOND,
                isDownloaded = book.isDownloaded,
            )
        }
    }

    /** The listener's own streaks, this week's listening time and top genres, as the stats screen shows them. */
    suspend fun listeningStats(): ListeningStats {
        val week = stats.observeWeeklyStats().first()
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
        const val SEARCH_LIMIT = 10

        /** How many books in progress are answered when no limit is given. */
        const val DEFAULT_CONTINUE_LIMIT = 5

        /** The most books in progress one call answers with. */
        const val MAX_CONTINUE_LIMIT = 20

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
