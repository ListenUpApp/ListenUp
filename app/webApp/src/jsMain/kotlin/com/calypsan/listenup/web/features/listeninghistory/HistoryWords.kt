package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySitting
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.history.TimelinePoint
import com.calypsan.listenup.client.playback.PlaybackPresets
import kotlin.time.Duration.Companion.milliseconds

/**
 * The listening history's words. Web keeps no string catalog; these mirror the `history` group of `en.json`,
 * and [SpokenHistory] has those only a screen reader says.
 */
internal object HistoryWords {
    const val TITLE = "Listening history"
    const val HISTORY = "History"
    const val YOUR_LISTENING = "Your listening"
    const val LOADING = "Loading your listening history"
    const val EMPTY = "Your listening shows up here, day by day."
    const val GO_TO_LIBRARY = "Go to Library"
    const val COULDNT_LOAD = "Couldn't load your listening history."
    const val TRY_AGAIN = "Try again"
    const val SITTING_DETAILS = "Sitting details"
    const val PLACES = "Places in this sitting"
    const val PLAY_WHERE_STOPPED = "Play from where you stopped"
    const val PLAY_WHERE_STARTED = "Play from where you started"
    const val ALL_FOR_THIS_BOOK = "All listening for this book"
    const val HELD = "This book is waiting for an admin's review, so it can't be played."
    const val REMOVED_BOOK = "A book no longer in your library"
    const val UNDO = "Undo"
    private const val IMPORTED = "Imported"

    /** "47m", "1h 16m", "2h", or "14s" under a minute. */
    fun length(ms: Long): String =
        if (ms < MILLIS_PER_MINUTE) {
            "${wholeSeconds(ms)}s"
        } else {
            DurationFormatter.hoursMinutesCompact(ms.milliseconds)
        }

    /** "14 sittings · 7h 55m". */
    fun totals(totals: ListeningTotals): String =
        "${counted(totals.sittings.toLong(), "sitting")} · ${length(totals.listenedMs)}"

    /** "3 brief plays". */
    fun briefPlays(count: Int): String = counted(count.toLong(), "brief play")

    /** What a book is called here: its title, or the line a removed one gets, since history never kept its name. */
    fun title(book: HistoryBook): String =
        when (book) {
            is HistoryBook.InLibrary -> book.title
            is HistoryBook.Removed -> REMOVED_BOOK
        }

    /** What is worth saying of how a sitting was heard: "1.5×", "on iPad, then iPhone", "Imported". Often nothing. */
    fun circumstances(sitting: HistorySitting): List<String> =
        listOfNotNull(
            sitting.speed?.let(::speed),
            devices(sitting)?.let { "on $it" },
            IMPORTED.takeIf { sitting.isImported },
        )

    /** The detail's second line, "On iPad" or "Imported", or null when there is nothing to say. */
    fun source(sitting: HistorySitting): String? =
        listOfNotNull(devices(sitting)?.let { "On $it" }, IMPORTED.takeIf { sitting.isImported })
            .joinToString(" · ")
            .ifEmpty { null }

    fun speed(speed: Float): String = PlaybackPresets.speedLabel(speed)

    fun listened(ms: Long): String = "${length(ms)} listened"

    /** "Ch 12 · 4:02", "Part One · 4:02" in a chapter without a number, or "2:14:05" where the book has no chapter. */
    fun place(place: HistoryPlace): String {
        val position = DurationFormatter.playbackClock(place.inChapterMs.milliseconds)
        val chapter = place.chapterNumber?.let { "Ch $it" } ?: place.chapterTitle
        return listOfNotNull(chapter, position).joinToString(" · ")
    }

    /** The heading of one point on the timeline. */
    fun point(point: TimelinePoint): String =
        when (point) {
            is TimelinePoint.Started -> "Started here"
            is TimelinePoint.Paused -> "Paused ${pause(point.lengthMs)}"
            is TimelinePoint.Skipped -> "Skipped to ${place(point.place)}"
            is TimelinePoint.Stopped -> "Stopped here"
        }

    /** The places a timeline point names under its heading: a skip's is where it left from. */
    fun pointPlace(point: TimelinePoint): String =
        if (point is TimelinePoint.Skipped) "from ${place(point.from)}" else place(point.place)

    fun playingFrom(place: HistoryPlace): String = "Playing from ${place(place)}"

    private fun devices(sitting: HistorySitting): String? =
        sitting.devices.reduceOrNull { first, next -> "$first, then $next" }

    /** "6 min", or "1h 5m" for a pause that long. */
    private fun pause(ms: Long): String = if (ms < MILLIS_PER_HOUR) "${ms / MILLIS_PER_MINUTE} min" else length(ms)

    private const val MILLIS_PER_HOUR = 3_600_000L
}
