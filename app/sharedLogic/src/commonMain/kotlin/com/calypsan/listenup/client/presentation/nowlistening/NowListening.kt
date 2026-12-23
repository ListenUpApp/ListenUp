package com.calypsan.listenup.client.presentation.nowlistening

import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.presentation.player.ChapterName
import kotlin.time.Duration.Companion.milliseconds

/**
 * What a home-screen widget shows: the book the listener is in and where they are. A picture that was true when it was
 * drawn, never a live meter. Produced only by [ObserveNowListening].
 */
sealed interface NowListening {
    /** Nobody is signed in: no book, and nothing left from whoever was. */
    data object SignedOut : NowListening

    /** Signed in with no book in progress. */
    data object NothingPlayed : NowListening

    /**
     * A book to go on with.
     *
     * @property chapter what the book calls the current chapter, or null for a book without chapters.
     * @property isPlaying audio is moving on this device; a stall keeps the last settled answer.
     * @property upNext the other books on Continue Listening, most recent first, at most [MAX_UP_NEXT].
     */
    data class Listening(
        val book: NowListeningBook,
        val chapter: ChapterName?,
        val isPlaying: Boolean,
        val upNext: List<NowListeningBook>,
    ) : NowListening

    /** The up-next limit. */
    companion object {
        /** The most books [Listening.upNext] holds. */
        const val MAX_UP_NEXT: Int = 3
    }
}

/**
 * A book as a widget shows it.
 *
 * @property progress how far through, `0..1`, for the bar.
 * @property timeLeftMs what is left to listen to, in milliseconds.
 */
data class NowListeningBook(
    val bookId: String,
    val title: String,
    val authorNames: String,
    val coverPath: String?,
    val coverHash: String?,
    val progress: Float,
    val timeLeftMs: Long,
) {
    /** "Almost done", "45 min left", "2h 15m left". */
    val timeLeft: String get() = DurationFormatter.timeLeft(timeLeftMs.milliseconds)
}

/**
 * Whether [other] differs from this by nothing but listening time passing within the same chapter. A platform may leave
 * such a step undrawn (with the screen off, or to save a widget's update budget).
 */
fun NowListening.differsOnlyInTime(other: NowListening): Boolean = this != other && withoutTime() == other.withoutTime()

/** Whether both draw the same: [NowListeningBook.timeLeftMs] counts by the whole minute, the finest a widget prints. */
internal fun NowListening.drawsLike(other: NowListening): Boolean = toTheMinute() == other.toTheMinute()

private fun NowListening.withoutTime(): NowListening = mapBooks { it.copy(progress = 0f, timeLeftMs = 0L) }

private fun NowListening.toTheMinute(): NowListening =
    mapBooks { it.copy(progress = 0f, timeLeftMs = it.timeLeftMs.milliseconds.inWholeMinutes) }

private fun NowListening.mapBooks(transform: (NowListeningBook) -> NowListeningBook): NowListening =
    when (this) {
        NowListening.SignedOut, NowListening.NothingPlayed -> this
        is NowListening.Listening -> copy(book = transform(book), upNext = upNext.map(transform))
    }

/** A Continue Listening book as an up-next row; its progress and time left are that book's own. */
internal fun ContinueListeningBook.toNowListeningBook(): NowListeningBook =
    NowListeningBook(
        bookId = bookId,
        title = title,
        authorNames = authorNames,
        coverPath = coverPath,
        coverHash = coverHash,
        progress = progress,
        timeLeftMs = timeRemainingMs,
    )
