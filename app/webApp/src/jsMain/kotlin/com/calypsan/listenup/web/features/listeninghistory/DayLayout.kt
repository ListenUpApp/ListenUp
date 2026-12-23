package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.client.domain.history.HistoryDay

/**
 * Consecutive days of one month: `days[first]` to `days[last]`.
 *
 * @property month the month, `2026-11`.
 * @property isHeaded whether the list names it. The current month goes unnamed: its days say "Today" or a weekday.
 */
internal data class MonthRun(
    val month: String,
    val first: Int,
    val last: Int,
    val isHeaded: Boolean,
)

/** [days], newest first, by month. */
internal fun monthRuns(
    days: List<HistoryDay>,
    today: String,
): List<MonthRun> {
    val runs = mutableListOf<MonthRun>()
    days.forEachIndexed { index, day ->
        val month = day.date.take(MONTH_LENGTH)
        val current = runs.lastOrNull()
        if (current?.month == month) {
            runs[runs.lastIndex] = current.copy(last = index)
        } else {
            runs += MonthRun(month, first = index, last = index, isHeaded = month != today.take(MONTH_LENGTH))
        }
    }
    return runs
}

/** The days to draw, `[first, end)`. */
internal data class DayWindow(
    val first: Int,
    val end: Int,
)

/** Where each day's card starts and ends in the list, in pixels from the list's top. */
internal class DayOffsets(
    runs: List<MonthRun>,
    days: List<HistoryDay>,
    val headingHeight: Double,
    heightOf: (HistoryDay) -> Double,
) {
    private val tops = DoubleArray(days.size)
    private val bottoms = DoubleArray(days.size)

    /** The whole list's height. */
    val total: Double get() = bottoms.lastOrNull() ?: 0.0

    init {
        var y = 0.0
        runs.forEach { run ->
            if (run.isHeaded) y += headingHeight
            for (index in run.first..run.last) {
                tops[index] = y
                y += heightOf(days[index])
                bottoms[index] = y
            }
        }
    }

    fun top(day: Int): Double = tops[day]

    fun bottom(day: Int): Double = bottoms[day]

    /** The days that reach into [top] to [bottom]; at least one, so the list never draws nothing. */
    fun windowOver(
        top: Double,
        bottom: Double,
    ): DayWindow {
        if (tops.isEmpty()) return DayWindow(0, 0)
        val first = bottoms.indexOfFirst { it > top }.takeIf { it >= 0 } ?: tops.lastIndex
        val end = tops.indexOfFirst { it >= bottom }.takeIf { it >= 0 } ?: tops.size
        return DayWindow(first, end.coerceAtLeast(first + 1))
    }
}

/**
 * How tall each day's card is: measured where it has been drawn, estimated from what it holds where it has not.
 *
 * Kept past the page, so coming Back to a long history finds every card where it was left.
 */
internal class DayHeights {
    private val measured = HashMap<String, Double>()
    private var width = 0.0

    /** How the first cards drawn compare with their estimates: near 1, and more with larger text. */
    private var scale: Double? = null

    /** A month heading's height, all of them alike. */
    var heading: Double = ESTIMATED_HEADING_PX
        private set

    /** Goes up when the height of a day that is not drawn may have changed, and so the space left for it. */
    var revision = 0
        private set

    fun of(day: HistoryDay): Double = measured[day.date] ?: (estimate(day) * (scale ?: 1.0))

    /** Notes what the drawn [days] and [heading] came out at. */
    fun record(
        days: Map<HistoryDay, Double>,
        heading: Double?,
    ) {
        days.forEach { [day, height] -> measured[day.date] = height }
        if (scale == null && days.isNotEmpty()) {
            scale = days.values.sum() / days.keys.sumOf(::estimate)
            revision++
        }
        if (heading != null && heading != this.heading) {
            this.heading = heading
            revision++
        }
    }

    /** Text wraps differently at another width, so nothing measured at the old one holds. */
    fun atWidth(width: Double) {
        if (width == this.width) return
        this.width = width
        measured.clear()
        scale = null
        revision++
    }

    private fun estimate(day: HistoryDay): Double =
        ESTIMATED_CARD_PX + day.sittings.size * ESTIMATED_ROW_PX + if (day.brief.isEmpty()) 0.0 else ESTIMATED_BRIEF_PX
}

/** `2026-11` of `2026-11-28`. */
private const val MONTH_LENGTH = 7

/** A card's header and borders, and the space beneath it. */
private const val ESTIMATED_CARD_PX = 65.0
private const val ESTIMATED_ROW_PX = 85.0
private const val ESTIMATED_BRIEF_PX = 45.0
private const val ESTIMATED_HEADING_PX = 48.0
