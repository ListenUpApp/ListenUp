package com.calypsan.listenup.client.domain.model

import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.partNote
import com.calypsan.listenup.domain.BookProgress
import kotlin.time.Duration.Companion.milliseconds

/**
 * Domain model for a book in the "Continue Listening" section.
 *
 * Combines playback progress data with book metadata for UI display. Its progress, percent and time left are
 * [BookProgress]'s, read from [currentPositionMs] and [totalDurationMs]: never a second rule.
 *
 * @property narratorNames the narrators joined with ", ", or null when the book names none.
 * @property narratedByAi whether an AI voice reads it; the book then names no narrator.
 * @property lastPlayedAtMs when the reader last played it, epoch ms (the position's lastPlayedAt, else its updatedAt).
 * @property isDownloaded every file is on this device, so it plays with no server.
 * @property part the part of the book the reader is in, when that is what they were listening to; null for the book. A
 *   card then stands for the part and draws the `shown…` values; the others are always the book's.
 */
data class ContinueListeningBook(
    val bookId: String,
    val title: String,
    val authorNames: String,
    val narratorNames: String?,
    val narratedByAi: Boolean = false,
    val coverPath: String?,
    val coverHash: String? = null,
    val currentPositionMs: Long,
    val totalDurationMs: Long,
    val lastPlayedAtMs: Long,
    val isDownloaded: Boolean,
    val part: BookPartInProgress? = null,
) {
    /**
     * Where the reader is, by the one rule. Continue Listening holds only unfinished books, so this is
     * [BookProgress.InProgress] except for a book whose length is not known yet, which has no percent to show.
     */
    private val inProgress: BookProgress.InProgress?
        get() = BookProgress.of(currentPositionMs, totalDurationMs, finishedFlag = false) as? BookProgress.InProgress

    /** How far through, `0..1`, for the bar; 0 for a book of unknown length. */
    val progress: Float
        get() = inProgress?.fraction ?: 0f

    /** The percent to print ([BookProgress.InProgress.percent]); 0 for a book of unknown length. */
    val progressPercent: Int
        get() = inProgress?.percent ?: 0

    /** Time remaining in milliseconds ([BookProgress.InProgress.remainingMs]); 0 for a book of unknown length. */
    val timeRemainingMs: Long
        get() = inProgress?.remainingMs ?: 0L

    /**
     * Human-readable time remaining.
     * Examples: "Almost done", "45 min left", "2h 15m left"
     */
    val timeRemainingFormatted: String
        get() = formatDuration(timeRemainingMs)

    /** What a card goes by: the name of the [part] the reader is in, or the book's title. */
    val shownTitle: String
        get() = part?.run { part.name } ?: title

    /** Where the [part] is from, for the line under [shownTitle]; null for a book, which has [authorNames] there. */
    val note: EntryNote?
        get() = part?.let { partNote(it.part.name, bookTitle = title) }

    /** How far through what [shownTitle] names, `0..1`, for the bar. */
    val shownProgress: Float
        get() = part?.fraction ?: progress

    /** The percent to print of what [shownTitle] names. */
    val shownPercent: Int
        get() = part?.percent ?: progressPercent

    /** What is left of what [shownTitle] names. */
    val shownRemainingMs: Long
        get() = part?.remainingMs ?: timeRemainingMs

    /** [shownRemainingMs] in the words of [timeRemainingFormatted]. */
    val shownTimeLeft: String
        get() = formatDuration(shownRemainingMs)

    companion object {
        /**
         * Format milliseconds into human-readable duration.
         */
        fun formatDuration(ms: Long): String = DurationFormatter.timeLeft(ms.milliseconds)
    }
}
