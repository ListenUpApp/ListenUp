package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState

/**
 * The days with listening, newest first, under a marker for each past month, with a thumb to cross years by.
 *
 * It opens at the day it was asked to, once: after that it stays where the listener left it.
 *
 * @param selectedKey the sitting that is open beside the list, or null when none is.
 * @param showsBook whether each row says which book it was.
 * @param sideMargin the room left at the rows' sides.
 */
@Composable
internal fun HistoryList(
    state: ListeningHistoryUiState.Ready,
    formats: HistoryFormats,
    selectedKey: String?,
    showsBook: Boolean,
    onOpen: (key: String) -> Unit,
    modifier: Modifier = Modifier,
    sideMargin: Dp = Spacing.lg,
) {
    var expandedDays by rememberSaveable { mutableStateOf<List<String>>([]) }
    val months =
        remember(state.today, state.days, expandedDays) {
            historyMonths(state.today, state.days, expandedDays.toSet())
        }
    val opening = remember { state.openDay?.let(months::indexOfDay) ?: 0 }
    val listState =
        rememberLazyListState(
            initialFirstVisibleItemIndex = opening,
            initialFirstVisibleItemScrollOffset = if (months.isUnderMarker(opening)) -monthMarkerHeightPx() else 0,
        )
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = sideMargin, end = sideMargin, bottom = Spacing.lg),
        ) {
            months.forEach { month ->
                if (month.hasMarker) {
                    stickyHeader(key = "month-${month.month}", contentType = "month") {
                        MonthMarker(remember(month.month, formats) { formats.month(month.month) })
                    }
                }
                items(items = month.entries, key = { it.key }, contentType = { it::class }) { entry ->
                    HistoryItem(
                        entry = entry,
                        formats = formats,
                        selectedKey = selectedKey,
                        showsBook = showsBook,
                        onOpen = onOpen,
                        onToggleBrief = { date ->
                            expandedDays = if (date in expandedDays) expandedDays - date else expandedDays + date
                        },
                    )
                }
            }
        }
        HistoryScrollThumb(
            months = months,
            listState = listState,
            formats = formats,
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

@Composable
private fun LazyItemScope.HistoryItem(
    entry: HistoryEntry,
    formats: HistoryFormats,
    selectedKey: String?,
    showsBook: Boolean,
    onOpen: (key: String) -> Unit,
    onToggleBrief: (date: String) -> Unit,
) {
    when (entry) {
        is HistoryEntry.DayHeading -> {
            DayHeading(entry.day, formats)
        }

        is HistoryEntry.Sitting -> {
            SittingRow(
                sitting = entry.sitting,
                position = entry.position,
                formats = formats,
                isSelected = entry.sitting.key == selectedKey,
                showsBook = showsBook,
                onOpen = onOpen,
            )
        }

        is HistoryEntry.BriefPlays -> {
            BriefPlaysRow(entry, showsBook = showsBook, onToggle = { onToggleBrief(entry.date) })
        }

        is HistoryEntry.BriefPlay -> {
            BriefPlayRow(
                sitting = entry.sitting,
                position = entry.position,
                formats = formats,
                isSelected = entry.sitting.key == selectedKey,
                showsBook = showsBook,
                onOpen = onOpen,
                modifier = Modifier.animateItem(),
            )
        }
    }
}

/** Whether the item at [index] stands below its month's marker, which would cover it at the top of the list. */
private fun List<HistoryMonth>.isUnderMarker(index: Int): Boolean {
    val starts = startIndexes()
    val month = starts.indexOfLast { it <= index }
    return month >= 0 && this[month].hasMarker && starts[month] != index
}

/** How tall a month's marker stands at the listener's text size. */
@Composable
private fun monthMarkerHeightPx(): Int {
    val lineHeight = MaterialTheme.typography.titleLarge.lineHeight
    return with(LocalDensity.current) { maxOf(MonthMarkerHeight.toPx(), lineHeight.toPx() + Spacing.sm.toPx()).toInt() }
}
