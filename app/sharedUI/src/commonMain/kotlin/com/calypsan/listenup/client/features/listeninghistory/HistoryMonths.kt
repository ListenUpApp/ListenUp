package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.runtime.Immutable
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.HistorySitting

/**
 * One month of the list.
 *
 * @property month the month, ISO-8601 (`2026-11`).
 * @property hasMarker whether its name stands above it. This month's days need none.
 */
@Immutable
internal data class HistoryMonth(
    val month: String,
    val hasMarker: Boolean,
    val entries: List<HistoryEntry>,
) {
    /** How many items of the list it takes, its marker included. */
    val itemCount: Int get() = entries.size + if (hasMarker) 1 else 0
}

/** One item of the list. */
@Immutable
internal sealed interface HistoryEntry {
    /** Names the item for as long as it is there, so the list keeps its place as sync adds days above. */
    val key: String

    /** A day's name and total. */
    data class DayHeading(
        val day: HistoryDay,
    ) : HistoryEntry {
        override val key = "day-${day.date}"
    }

    /** A real listen. */
    data class Sitting(
        val sitting: HistorySitting,
        val position: SegmentPosition,
    ) : HistoryEntry {
        override val key = "sitting-${sitting.key}"
    }

    /** A day's plays of under a minute, folded into a line. */
    data class BriefPlays(
        val date: String,
        val count: Int,
        val isExpanded: Boolean,
        val position: SegmentPosition,
    ) : HistoryEntry {
        override val key = "brief-$date"
    }

    /** One of those plays, once the line is unfolded. */
    data class BriefPlay(
        val sitting: HistorySitting,
        val position: SegmentPosition,
    ) : HistoryEntry {
        override val key = "brief-play-${sitting.key}"
    }
}

/** Where a row stands among its day's [count] rows, which decides the corners it rounds. */
@Immutable
internal data class SegmentPosition(
    val index: Int,
    val count: Int,
)

/** [days] as the list shows them, month by month, with the brief plays of the [expandedDays] unfolded. */
internal fun historyMonths(
    today: String,
    days: List<HistoryDay>,
    expandedDays: Set<String>,
): List<HistoryMonth> =
    days
        .groupBy { it.date.month() }
        .map { [month, monthDays] ->
            HistoryMonth(
                month = month,
                hasMarker = month != today.month(),
                entries = monthDays.flatMap { it.entries(isExpanded = it.date in expandedDays) },
            )
        }

private fun HistoryDay.entries(isExpanded: Boolean): List<HistoryEntry> {
    val unfolded = if (isExpanded) brief else []
    val rows = sittings.size + (if (brief.isEmpty()) 0 else 1) + unfolded.size
    return buildList {
        add(HistoryEntry.DayHeading(this@entries))
        sittings.forEachIndexed { index, sitting ->
            add(HistoryEntry.Sitting(sitting, SegmentPosition(index, rows)))
        }
        if (brief.isNotEmpty()) {
            add(
                HistoryEntry.BriefPlays(
                    date = date,
                    count = brief.size,
                    isExpanded = isExpanded,
                    position = SegmentPosition(sittings.size, rows),
                ),
            )
        }
        unfolded.forEachIndexed { index, sitting ->
            add(HistoryEntry.BriefPlay(sitting, SegmentPosition(sittings.size + 1 + index, rows)))
        }
    }
}

/** The list position where each month starts, in the months' own order. */
internal fun List<HistoryMonth>.startIndexes(): List<Int> =
    runningFold(0) { start, month -> start + month.itemCount }.dropLast(1)

/**
 * The list position to open [date] at, or null when no month has it. A month's first day opens at the month's marker,
 * so that both can be read.
 */
internal fun List<HistoryMonth>.indexOfDay(date: String): Int? {
    var start = 0
    forEach { month ->
        val inMonth = month.entries.indexOfFirst { it is HistoryEntry.DayHeading && it.day.date == date }
        when {
            inMonth == 0 -> return start
            inMonth > 0 -> return start + inMonth + if (month.hasMarker) 1 else 0
            else -> start += month.itemCount
        }
    }
    return null
}

private fun String.month(): String = substringBeforeLast('-')
