package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.segmentColor
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.history_couldnt_load
import listenup.composeapp.generated.resources.history_empty
import listenup.composeapp.generated.resources.history_go_to_library
import listenup.composeapp.generated.resources.history_loading_a11y
import org.jetbrains.compose.resources.stringResource

/** Nothing listened to yet, and the way to something to listen to. */
@Composable
internal fun HistoryEmpty(
    onGoToLibrary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    HistoryNote(text = stringResource(Res.string.history_empty), modifier = modifier) {
        FilledTonalButton(
            onClick = {
                haptics.press()
                onGoToLibrary()
            },
            modifier = Modifier.heightIn(min = MinTouchTarget),
        ) {
            Text(stringResource(Res.string.history_go_to_library))
        }
    }
}

/** The history couldn't be read. */
@Composable
internal fun HistoryError(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    HistoryNote(text = stringResource(Res.string.history_couldnt_load), modifier = modifier) {
        Button(
            onClick = {
                haptics.press()
                onRetry()
            },
            modifier = Modifier.heightIn(min = MinTouchTarget),
        ) {
            Text(stringResource(Res.string.common_try_again))
        }
    }
}

/** One sentence and one button in the middle of the screen, scrolling where large text outgrows it. */
@Composable
private fun HistoryNote(
    text: String,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(Spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            action()
        }
    }
}

/** How many rows each day of the skeleton has. */
private val SkeletonDays = [2, 1, 3]

/** The list's own shapes while it is read, so that nothing jumps when the days arrive. */
@Composable
internal fun HistorySkeleton(
    showsBook: Boolean,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(Res.string.history_loading_a11y)
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .clipToBounds()
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .clearAndSetSemantics { contentDescription = label },
    ) {
        SkeletonDays.forEach { rows ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(MinTouchTarget)
                        .padding(start = Spacing.lg, top = Spacing.lg, end = Spacing.lg),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SkeletonLine(DayNameWidth)
                SkeletonLine(TotalWidth)
            }
            repeat(rows) { index -> SkeletonRow(SegmentPosition(index, rows), showsBook) }
        }
    }
}

@Composable
private fun SkeletonRow(
    position: SegmentPosition,
    showsBook: Boolean,
) {
    Row(
        modifier =
            Modifier
                .segment(position, segmentColor)
                .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        if (showsBook) {
            Spacer(
                Modifier
                    .size(RowCoverSize)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small),
            )
        }
        Column(
            modifier = Modifier.heightIn(min = if (showsBook) SkeletonWordsHeight else 0.dp).padding(top = Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            SkeletonLine(TitleWidth)
            SkeletonLine(TimeWidth)
            if (showsBook) SkeletonLine(PlaceWidth)
        }
    }
}

@Composable
private fun SkeletonLine(width: Dp) {
    Spacer(
        Modifier
            .size(width = width, height = SkeletonLineHeight)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
    )
}

private val SkeletonLineHeight = 12.dp
private val SkeletonWordsHeight = 64.dp
private val DayNameWidth = 72.dp
private val TotalWidth = 48.dp
private val TitleWidth = 130.dp
private val TimeWidth = 118.dp
private val PlaceWidth = 154.dp
