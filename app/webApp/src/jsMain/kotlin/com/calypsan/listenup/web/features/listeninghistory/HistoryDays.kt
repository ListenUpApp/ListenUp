package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.web.design.LocalScrollport
import com.calypsan.listenup.web.design.Panel
import com.calypsan.listenup.web.nav.focusWithoutScroll
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

/** What a history list keeps between visits, so Back finds it as it was left. */
internal class HistoryListMemory {
    val heights = DayHeights()

    /** The days last drawn, or null before the first visit. */
    var window: DayWindow? = null

    /** The dates whose brief plays are shown. */
    val opened = mutableStateSetOf<String>()
}

/** What a row needs beyond its own sitting. */
internal class RowContext(
    val clock: HistoryClock,
    /** One book's own list, where no row repeats the book. */
    val isOneBook: Boolean,
    /** The open sitting's key, or null. */
    val openKey: String?,
    /** Whether a sitting opens in the column beside the list, rather than in a sheet over it. */
    val hasColumn: Boolean,
    /** A row was pressed: its sitting's key, and the row, which focus returns to. */
    val onPress: (key: String, row: HTMLElement) -> Unit,
)

/**
 * The days of a history, newest first, each month but the current one under its name.
 *
 * Only the days around the screen are in the page ([DayScroll]); outside the shell, where nothing scrolls, all are.
 * [landsOnDay] opens the list at the day the address names, and puts keyboard focus on its heading.
 */
@Composable
internal fun HistoryDays(
    state: ListeningHistoryUiState.Ready,
    rows: RowContext,
    memory: HistoryListMemory,
    landsOnDay: Boolean,
) {
    val scrollport = LocalScrollport.current
    val scroll =
        remember(scrollport, memory) {
            scrollport?.let { DayScroll(it, memory.heights, startsAt = memory.window.takeUnless { landsOnDay }) }
        }
    val runs = remember(state.days, state.today) { monthRuns(state.days, state.today) }
    val offsets = scroll?.offsetsOf(state.days, runs)
    val window = scroll?.window?.within(state.days.size) ?: DayWindow(0, state.days.size)

    Div(attrs = {
        classes("hl-days")
        ref { element ->
            val detach = scroll?.attach(element)
            onDispose { detach?.invoke() }
        }
    }) {
        val drawn = runs.filter { it.last >= window.first && it.first < window.end }
        Spacer(offsets?.let { spaceBefore(drawn.first(), it) })
        drawn.forEach { run ->
            key(run.month) {
                Div {
                    if (run.isHeaded) MonthHeading(rows.clock.month(state.days[run.first].date))
                    val first = maxOf(run.first, window.first)
                    Spacer(offsets?.let { it.top(first) - it.top(run.first) })
                    for (index in first until minOf(run.last + 1, window.end)) {
                        val day = state.days[index]
                        key(day.date) { DayCard(day, rows, memory) }
                    }
                }
            }
        }
        Spacer(offsets?.let { it.total - it.bottom(window.end - 1) })
    }

    SideEffect {
        memory.window = window
        scroll?.settle()
    }
    val landing = state.openDay.takeIf { landsOnDay }
    LaunchedEffect(scroll, landing) {
        if (landing == null) return@LaunchedEffect
        (scroll?.goTo(landing)?.querySelector("h2") as? HTMLElement)?.let(::focusWithoutScroll)
    }
}

/** The height of everything above [run], whose own heading is drawn. */
private fun spaceBefore(
    run: MonthRun,
    offsets: DayOffsets,
): Double = offsets.top(run.first) - if (run.isHeaded) offsets.headingHeight else 0.0

private fun DayWindow.within(count: Int): DayWindow = DayWindow(first.coerceAtMost(count - 1), end.coerceIn(1, count))

/** The room of days that are not drawn. */
@Composable
private fun Spacer(height: Double?) {
    if (height == null) return
    Div(attrs = {
        attr("aria-hidden", "true")
        style { property("height", "${height}px") }
    })
}

@Composable
private fun MonthHeading(name: String) {
    H2(attrs = {
        classes("hl-month")
        attr(MONTH_ATTR, "")
    }) { Text(name) }
}

/** One day: its sittings, then its plays of under a minute folded into one line. */
@Composable
private fun DayCard(
    day: HistoryDay,
    rows: RowContext,
    memory: HistoryListMemory,
) {
    Div(attrs = {
        classes("hl-day")
        attr(DAY_ATTR, day.date)
    }) {
        Panel(
            title = rows.clock.day(day.date),
            flush = true,
            spokenCount = "${SpokenHistory.length(day.listenedMs)} listened",
            trailing = { Span(attrs = { classes("hl-tot") }) { Text(HistoryWords.length(day.listenedMs)) } },
        ) {
            day.sittings.forEach { sitting -> key(sitting.key) { SittingRow(sitting, rows) } }
            if (day.brief.isNotEmpty()) {
                val isOpen = day.date in memory.opened
                BriefPlays(
                    day = day,
                    rows = rows,
                    isOpen = isOpen,
                    onToggle = { if (isOpen) memory.opened -= day.date else memory.opened += day.date },
                )
            }
        }
    }
}
