package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import com.calypsan.listenup.client.design.util.rememberDateFormatter
import com.calypsan.listenup.client.features.nowplaying.components.rememberClockTimeFormatter
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.history_yesterday
import listenup.composeapp.generated.resources.home_today
import org.jetbrains.compose.resources.stringResource

/**
 * How the history writes its days and clock times. Made once for the screen, since a formatter is too dear to make for
 * every row of a long list.
 *
 * @property clockTime the one way a time of day is written here, in the zone the days are counted in.
 */
@Immutable
internal class HistoryFormats(
    private val today: String,
    private val todayWord: String,
    private val yesterdayWord: String,
    private val dates: DateFormats,
    val clockTime: (epochMs: Long) -> String,
) {
    private val todayDate = LocalDate.parse(today)
    private val yesterday = todayDate.minus(1, DateTimeUnit.DAY).toString()

    /** A day's heading: "Today", "Yesterday", "Tuesday 15 December", and with its year when that is not this one. */
    fun dayHeading(date: String): String =
        when {
            date == today -> todayWord
            date == yesterday -> yesterdayWord
            isThisYear(date) -> dates.weekdayDate(date)
            else -> dates.weekdayDateYear(date)
        }

    /** The day as a few words beside other facts: "Today", "Tuesday" within the last week, else "10 December". */
    fun shortDay(date: String): String =
        when {
            date == today -> todayWord
            date == yesterday -> yesterdayWord
            LocalDate.parse(date).daysUntil(todayDate) in 0 until DAYS_PER_WEEK -> dates.weekday(date)
            isThisYear(date) -> dates.date(date)
            else -> dates.dateYear(date)
        }

    /** "November 2026", for a [HistoryMonth]'s own month. */
    fun month(month: String): String = dates.month("$month-01")

    /** The clock at [startMs] and [endMs], an am or pm they share written once: "9:41" and "10:38 pm". */
    fun clockTimes(
        startMs: Long,
        endMs: Long,
    ): Pair<String, String> = withSharedMarkerOnce(clockTime(startMs), clockTime(endMs))

    private fun isThisYear(date: String): Boolean = date.substringBefore('-') == today.substringBefore('-')
}

/** The date layouts the history uses, each from an ISO-8601 date to the listener's own way of writing it. */
@Immutable
internal data class DateFormats(
    val weekdayDate: (String) -> String,
    val weekdayDateYear: (String) -> String,
    val weekday: (String) -> String,
    val date: (String) -> String,
    val dateYear: (String) -> String,
    val month: (String) -> String,
)

/**
 * The [HistoryFormats] for a history whose listener's date is [today].
 *
 * @param timeZone the zone its days are counted in, as an IANA id, which need not be the device's.
 */
@Composable
internal fun rememberHistoryFormats(
    today: String,
    timeZone: String,
): HistoryFormats {
    val todayWord = stringResource(Res.string.home_today)
    val yesterdayWord = stringResource(Res.string.history_yesterday)
    val clockTime = rememberClockTimeFormatter(timeZone)
    val weekdayDate = rememberDateFormatter("EEEEdMMMM")
    val weekdayDateYear = rememberDateFormatter("EEEEdMMMMy")
    val weekday = rememberDateFormatter("EEEE")
    val date = rememberDateFormatter("dMMMM")
    val dateYear = rememberDateFormatter("dMMMMy")
    val month = rememberDateFormatter("MMMMy")
    return remember(today, todayWord, yesterdayWord, clockTime, weekdayDate) {
        HistoryFormats(
            today = today,
            todayWord = todayWord,
            yesterdayWord = yesterdayWord,
            dates =
                DateFormats(
                    weekdayDate = weekdayDate,
                    weekdayDateYear = weekdayDateYear,
                    weekday = weekday,
                    date = date,
                    dateYear = dateYear,
                    month = month,
                ),
            clockTime = clockTime,
        )
    }
}

/**
 * [start] and [end] with a day-period marker they share written once, on the outer side: "9:41 pm" and "10:38 pm" are
 * "9:41" and "10:38 pm". A language that writes it first keeps it on the start. A 24-hour clock has none to share.
 */
internal fun withSharedMarkerOnce(
    start: String,
    end: String,
): Pair<String, String> {
    val trailing = start.takeLastWhile { !it.isDigit() }
    val leading = start.takeWhile { !it.isDigit() }
    return when {
        trailing.isNotBlank() && trailing == end.takeLastWhile { !it.isDigit() } -> start.removeSuffix(trailing) to end
        leading.isNotBlank() && leading == end.takeWhile { !it.isDigit() } -> start to end.removePrefix(leading)
        else -> start to end
    }
}

private const val DAYS_PER_WEEK = 7
