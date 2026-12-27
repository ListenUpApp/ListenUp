package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySitting
import com.calypsan.listenup.web.features.nowplaying.spokenDuration

/** What a screen reader says of the history where the page draws figures or a symbol. */
internal object SpokenHistory {
    /** [HistoryWords.length] in words: "1 hour 16 minutes", "14 seconds". */
    fun length(ms: Long): String =
        if (ms < MILLIS_PER_MINUTE) counted(wholeSeconds(ms), "second") else spokenDuration(ms)

    /** "Play from chapter 12, 4 minutes 2 seconds": a timeline button, which draws only the play symbol. */
    fun playFrom(place: HistoryPlace): String {
        val number = place.chapterNumber
        val title = place.chapterTitle
        return when {
            number != null && isBeginning(place) -> "Play from chapter $number, the beginning"
            number != null -> "Play from chapter $number, ${spokenPosition(place.inChapterMs)}"
            title != null && isBeginning(place) -> "Play from the beginning of $title"
            title != null -> "Play from $title, ${spokenPosition(place.inChapterMs)}"
            isBeginning(place) -> "Play from the beginning"
            else -> "Play from ${spokenPosition(place.inChapterMs)}"
        }
    }

    /** A row's name: "The Salt Road, 8:05–8:44 am, 39 minutes listened. Open details". */
    fun openSitting(
        sitting: HistorySitting,
        time: String,
    ): String = "${HistoryWords.title(sitting.book)}, $time, ${length(sitting.listenedMs)} listened. Open details"

    /** A brief play's name: "Winter Signal, 5:50 pm, 21 seconds. Open details". */
    fun openBrief(
        sitting: HistorySitting,
        time: String,
    ): String = "${HistoryWords.title(sitting.book)}, $time, ${length(sitting.listenedMs)}. Open details"

    /** A bar of Home's week: "Tuesday, 1 hour 46 minutes. Open this day". */
    fun openDay(
        day: String,
        listenedMs: Long,
    ): String = "$day, ${length(listenedMs)}. Open this day"

    /** A day of Home's week without listening, which opens nothing. */
    fun nothingOn(day: String): String = "$day, nothing"

    private fun isBeginning(place: HistoryPlace): Boolean = wholeSeconds(place.inChapterMs) == 0L

    /** "1 hour 4 minutes 2 seconds", with nothing said of a part that is zero. */
    private fun spokenPosition(ms: Long): String {
        val seconds = wholeSeconds(ms)
        return listOfNotNull(
            part(seconds / SECONDS_PER_HOUR, "hour"),
            part(seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE, "minute"),
            part(seconds % SECONDS_PER_MINUTE, "second"),
        ).joinToString(" ")
    }

    private fun part(
        count: Long,
        noun: String,
    ): String? = if (count == 0L) null else counted(count, noun)
}

/** "1 sitting", "14 sittings". */
internal fun counted(
    count: Long,
    noun: String,
): String = if (count == 1L) "1 $noun" else "$count ${noun}s"

/** Never negative: a clock put back can end a stretch before it began. */
internal fun wholeSeconds(ms: Long): Long = ms.coerceAtLeast(0) / MILLIS_PER_SECOND

private const val MILLIS_PER_SECOND = 1_000L
internal const val MILLIS_PER_MINUTE = 60_000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
