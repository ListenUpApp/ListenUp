package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.history_scrollbar_a11y
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private val ThumbWidth = 8.dp
private val ThumbHeight = 56.dp
private val ThumbEndMargin = 6.dp
private val LabelGap = 10.dp
private val LabelMinHeight = 40.dp
private val LabelElevation = 3.dp
private const val HIDE_AFTER_MS = 1_500L

/**
 * A thumb at the list's end that drags straight to another month and says which one is there. It shows while the list
 * moves and goes a moment after. A history within one month has nowhere further to go, so it gets none.
 *
 * To a screen reader it is a slider with a stop for every month, there whether or not it is showing.
 */
@Composable
internal fun HistoryScrollThumb(
    months: List<HistoryMonth>,
    listState: LazyListState,
    formats: HistoryFormats,
    modifier: Modifier = Modifier,
) {
    if (months.size < 2) return
    val haptics = LocalHaptics.current
    val starts = remember(months) { months.startIndexes() }
    val lastIndex = remember(months) { months.sumOf { it.itemCount } - 1 }
    val monthIndex by remember(starts, listState) {
        derivedStateOf { starts.indexOfLast { it <= listState.firstVisibleItemIndex }.coerceAtLeast(0) }
    }
    // Where the finger has the thumb, from 0 at the top to 1. Null when the list moves the thumb, not the thumb the list.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val scrolled by remember(lastIndex, listState) { derivedStateOf { listState.scrolledFraction(lastIndex) } }
    val isShown = rememberIsShown(isMoving = listState.isScrollInProgress || dragged != null)
    val alpha by animateFloatAsState(
        targetValue = if (isShown) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "historyThumb",
    )
    val monthName = remember(months, formats, monthIndex) { formats.month(months[monthIndex].month) }

    LaunchedEffect(monthIndex) { if (dragged != null) haptics.selectionTick() }

    BoxWithConstraints(modifier.fillMaxHeight(), contentAlignment = Alignment.TopEnd) {
        val travel = with(LocalDensity.current) { (maxHeight - ThumbHeight).toPx().coerceAtLeast(1f) }
        val drag =
            rememberDraggableState { delta ->
                val moved = ((dragged ?: scrolled) + delta / travel).coerceIn(0f, 1f)
                dragged = moved
                listState.requestScrollToItem((moved * lastIndex).roundToInt())
            }
        val scrollbarLabel = stringResource(Res.string.history_scrollbar_a11y)
        Box(
            modifier =
                Modifier
                    .offset { IntOffset(x = 0, y = ((dragged ?: scrolled) * travel).roundToInt()) }
                    .size(width = MinTouchTarget, height = ThumbHeight)
                    .semantics {
                        contentDescription = scrollbarLabel
                        stateDescription = monthName
                        progressBarRangeInfo =
                            ProgressBarRangeInfo(
                                current = monthIndex.toFloat(),
                                range = 0f..months.lastIndex.toFloat(),
                                steps = months.size - 2,
                            )
                        setProgress { asked ->
                            val month = asked.roundToInt().coerceIn(starts.indices)
                            listState.requestScrollToItem(starts[month])
                            true
                        }
                    }.draggable(
                        state = drag,
                        orientation = Orientation.Vertical,
                        // Hidden, it must leave the touches to the rows it lies over.
                        enabled = isShown,
                        startDragImmediately = true,
                        onDragStarted = { haptics.longPress() },
                        onDragStopped = { dragged = null },
                    ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            MonthLabel(
                name = monthName,
                modifier =
                    Modifier
                        .graphicsLayer { this.alpha = alpha }
                        .padding(end = ThumbEndMargin + ThumbWidth + LabelGap),
            )
            Box(
                Modifier
                    .graphicsLayer { this.alpha = alpha }
                    .padding(end = ThumbEndMargin)
                    .size(width = ThumbWidth, height = ThumbHeight)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
    }
}

/** The month's name beside the thumb, as wide as it needs to be. */
@Composable
private fun MonthLabel(
    name: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        // It floats over rows of any colour, and no tonal step would set it apart from them all.
        shadowElevation = LabelElevation,
        modifier =
            Modifier
                .wrapContentSize(align = Alignment.CenterEnd, unbounded = true)
                .then(modifier)
                .clearAndSetSemantics {},
    ) {
        Box(Modifier.heightIn(min = LabelMinHeight).padding(horizontal = Spacing.lg), Alignment.Center) {
            Text(text = name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** True while the list moves and for a moment after, so the thumb can still be caught. */
@Composable
private fun rememberIsShown(isMoving: Boolean): Boolean {
    var isShown by remember { mutableStateOf(false) }
    LaunchedEffect(isMoving) {
        if (!isMoving) delay(HIDE_AFTER_MS)
        isShown = isMoving
    }
    return isShown || isMoving
}

/** How far down its items the list is, from 0 at the top to 1 where the last one is in view. */
private fun LazyListState.scrolledFraction(lastIndex: Int): Float {
    val first = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex } ?: return 0f
    if (!canScrollForward) return 1f
    val intoFirst = if (first.size == 0) 0f else firstVisibleItemScrollOffset.toFloat() / first.size
    val visible = layoutInfo.visibleItemsInfo.size
    return ((firstVisibleItemIndex + intoFirst) / (lastIndex + 1 - visible).coerceAtLeast(1)).coerceIn(0f, 1f)
}
