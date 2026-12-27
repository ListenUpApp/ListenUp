package com.calypsan.listenup.client.domain.history

/**
 * A listener's history, or one book's part of it: what the history screen lists.
 *
 * @property today the listener's date now, ISO-8601, in the zone their days are counted in.
 * @property timeZone that zone's IANA id. Times beside [days] are written in it, or a day could hold another's times.
 * @property days the days with listening, newest first.
 * @property totals everything in [days] added up.
 */
internal class ListeningHistory(
    val today: String,
    val timeZone: String,
    val days: List<HistoryDay>,
    val totals: ListeningTotals,
    private val places: BookPlaces,
    private val records: List<SittingRecord>,
) {
    /** The sitting that holds the span [spanId], with its timeline, or null when no sitting does. */
    fun detailOf(spanId: String): HistoryDetail? =
        records
            .firstOrNull { record -> record.parts.any { it.id == spanId } }
            ?.let { HistoryDetail(sitting = it.sitting, timeline = timelineOf(it, places)) }
}

/** One sitting as the list shows it, with the spans it was made from, oldest first. */
internal data class SittingRecord(
    val sitting: HistorySitting,
    val parts: List<HistorySpan>,
)

/**
 * One day's listening. A sitting that crosses midnight belongs, whole, to the day it began.
 *
 * @property date the day, ISO-8601 (`2026-12-20`): kotlinx-datetime's own date does not cross to Swift.
 * @property listenedMs everything heard that day, brief plays included; time two devices shared counts once.
 * @property sittings the day's real listens, newest first.
 * @property brief its plays of under a minute, newest first.
 */
data class HistoryDay(
    val date: String,
    val listenedMs: Long,
    val sittings: List<HistorySitting>,
    val brief: List<HistorySitting>,
)

/**
 * One unbroken stretch of time with one book.
 *
 * @property key names this sitting to [com.calypsan.listenup.client.presentation.history.ListeningHistoryViewModel.open].
 * @property endedAtMs when it ended, or null for an imported one, whose end was never recorded.
 * @property listenedMs clock time heard: pauses are left out, and speed changes nothing.
 * @property from where in the book it began.
 * @property to where in the book it ended.
 * @property speed the speed most of it was heard at, or null when that was 1×.
 * @property devices the devices it was heard on, in order of first use; empty when that was only this one.
 * @property isImported whether it came from another audiobook server's history.
 */
data class HistorySitting(
    val key: String,
    val book: HistoryBook,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val listenedMs: Long,
    val from: HistoryPlace,
    val to: HistoryPlace,
    val speed: Float?,
    val devices: List<String>,
    val isImported: Boolean,
)

/** The book a sitting was with. */
sealed interface HistoryBook {
    /** The book's id, known even when nothing else is. */
    val bookId: String

    /**
     * A book in the library.
     *
     * @property isHeld whether it waits for an admin's review, and so can't be played.
     */
    data class InLibrary(
        override val bookId: String,
        val title: String,
        val authorName: String?,
        val coverPath: String?,
        val coverHash: String?,
        val isHeld: Boolean,
    ) : HistoryBook

    /** A book that was deleted, or that the listener can no longer see. History never kept its title. */
    data class Removed(
        override val bookId: String,
    ) : HistoryBook
}

/**
 * A place in a book.
 *
 * @property chapterNumber the number the chapter it is in is shown with, or null when the book has no chapter there,
 *   or one shown as its part's header.
 * @property chapterTitle that chapter's title, or null when the book has no chapter there. Without a [chapterNumber] it
 *   is the part's name, and says the place instead.
 * @property inChapterMs how far into the chapter, or into the book when there is no chapter.
 * @property bookMs how far into the book.
 */
data class HistoryPlace(
    val bookId: String,
    val chapterNumber: Int?,
    val chapterTitle: String?,
    val inChapterMs: Long,
    val bookMs: Long,
)

/** A sitting opened up: the sitting and the places in it to go back to, in the order they were heard. */
data class HistoryDetail(
    val sitting: HistorySitting,
    val timeline: List<TimelinePoint>,
)

/** One place in a sitting. */
sealed interface TimelinePoint {
    /** Where playing from this point starts. */
    val place: HistoryPlace

    /** When it happened, or null where an import did not record it. */
    val atMs: Long?

    /** Where the sitting began. */
    data class Started(
        override val place: HistoryPlace,
        override val atMs: Long?,
    ) : TimelinePoint

    /** Playing stopped here for [lengthMs], and [atMs] is when that began. */
    data class Paused(
        override val place: HistoryPlace,
        override val atMs: Long?,
        val lengthMs: Long,
    ) : TimelinePoint

    /** The listener moved from [from] to [place]. */
    data class Skipped(
        override val place: HistoryPlace,
        override val atMs: Long?,
        val from: HistoryPlace,
    ) : TimelinePoint

    /** Where the sitting ended. */
    data class Stopped(
        override val place: HistoryPlace,
        override val atMs: Long?,
    ) : TimelinePoint
}

/**
 * Listening added up.
 *
 * @property sittings how many real listens, those of a minute or more.
 * @property listenedMs clock time heard, brief plays included.
 */
data class ListeningTotals(
    val sittings: Int,
    val listenedMs: Long,
)
