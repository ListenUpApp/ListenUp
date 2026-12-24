package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.web.features.nowplaying.clockTime
import kotlinx.datetime.LocalDate
import kotlin.js.Date
import kotlin.js.dateLocaleOptions

/**
 * How the history names days and times, in the reader's own locale.
 *
 * @property today the listener's date now, ISO-8601: what "Today" and "Yesterday" are told by.
 * @property timeZone the IANA zone the days are counted in, so a time never contradicts the day it stands under.
 */
internal data class HistoryClock(
    val today: String,
    val timeZone: String,
) {
    /** A day card's heading: "Today", "Yesterday", "Tuesday 15 December", or with its year when that is not this one. */
    fun day(date: String): String =
        relative(date) ?: written(date) {
            weekday = IN_FULL
            day = AS_DIGITS
            month = IN_FULL
            if (!isThisYear(date)) year = AS_DIGITS
        }

    /** The same day beside other facts: its weekday alone in the last week, "10 December" before that. */
    fun shortDay(date: String): String =
        relative(date) ?: written(date) {
            if (daysAgo(date) in 0L until DAYS_PER_WEEK) {
                weekday = IN_FULL
            } else {
                day = AS_DIGITS
                month = IN_FULL
                if (!isThisYear(date)) year = AS_DIGITS
            }
        }

    /** "November 2026". */
    fun month(date: String): String =
        written(date) {
            month = IN_FULL
            year = AS_DIGITS
        }

    /**
     * "9:41–10:38 PM", "11:40 AM–12:25 PM", or "8:12 PM" alone when nobody recorded the end. The start leaves out an
     * AM or PM it shares with the end.
     */
    fun range(
        startMs: Long,
        endMs: Long?,
    ): String {
        val start = time(startMs)
        val end = endMs?.let(::time) ?: return start
        if (start == end) return start
        val half = dayHalf(end)
        val shared = half != null && half == dayHalf(start)
        return "${if (shared) start.removeSuffix(half) else start}–$end"
    }

    /** "9:41 PM" or "21:41". */
    fun time(epochMs: Long): String = clockTime(epochMs, timeZone)

    private fun relative(date: String): String? =
        when (daysAgo(date)) {
            0L -> "Today"
            1L -> "Yesterday"
            else -> null
        }

    private fun daysAgo(date: String): Long = LocalDate.parse(today).toEpochDays() - LocalDate.parse(date).toEpochDays()

    private fun isThisYear(date: String): Boolean = date.take(YEAR_LENGTH) == today.take(YEAR_LENGTH)
}

/** "Tuesday", for a bar of Home's week. */
internal fun weekdayName(date: String): String = written(date) { weekday = IN_FULL }

/** The words after the digits, with the space before them (" PM"), or null in a locale that writes none. */
private fun dayHalf(time: String): String? = time.takeLastWhile { !it.isDigit() }.ifEmpty { null }

/** A calendar date, not a moment: read and written in UTC so no zone can move it to its neighbour. */
private fun written(
    date: String,
    options: Date.LocaleOptions.() -> Unit,
): String =
    Date("${date}T00:00:00Z").toLocaleDateString(
        "default",
        dateLocaleOptions {
            timeZone = "UTC"
            options()
        },
    )

/** `Intl`'s word for a name that is not shortened: "December", not "Dec". */
private const val IN_FULL = "long"

/** `Intl`'s word for a number without a leading zero. */
private const val AS_DIGITS = "numeric"

private const val DAYS_PER_WEEK = 7L
private const val YEAR_LENGTH = 4
