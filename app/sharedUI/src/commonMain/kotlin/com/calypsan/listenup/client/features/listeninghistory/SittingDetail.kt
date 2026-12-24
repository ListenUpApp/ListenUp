package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isLargeFontScale
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDetail
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySitting
import com.calypsan.listenup.client.domain.history.TimelinePoint
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.history_all_for_book
import listenup.composeapp.generated.resources.history_book_held
import listenup.composeapp.generated.resources.history_listened
import listenup.composeapp.generated.resources.history_paused
import listenup.composeapp.generated.resources.history_paused_minutes
import listenup.composeapp.generated.resources.history_play_from_started
import listenup.composeapp.generated.resources.history_play_from_stopped
import listenup.composeapp.generated.resources.history_skipped_from
import listenup.composeapp.generated.resources.history_skipped_to
import listenup.composeapp.generated.resources.history_started_here
import listenup.composeapp.generated.resources.history_stopped_here
import listenup.composeapp.generated.resources.history_timeline_a11y
import org.jetbrains.compose.resources.stringResource

private val DetailCoverSize = 72.dp
private val DetailButtonHeight = 56.dp
private val TimelineRowHeight = 56.dp
private val TimelineTextStart = 28.dp
private val RailCentre = 8.dp
private val RailWidth = 2.dp
private val DotSize = 10.dp
private val PlayCircleSize = 40.dp
private val PlayIconSize = 20.dp
private const val MINUTE_MS = 60_000L

/** What can be done from an opened sitting. */
@Immutable
internal data class SittingDetailActions(
    /** Plays the book from a place in it. */
    val onPlay: (HistoryPlace) -> Unit,
    /** Opens everything listened to of this book, or null where that is already what is behind it. */
    val onOpenBookHistory: ((bookId: String) -> Unit)?,
)

/**
 * An opened sitting: the book, when and how it was heard, and every place in it to go back to. A held book can't be
 * played, so it says why and offers no place to play from.
 *
 * @param date the day the sitting is listed under, or null when its day is no longer known.
 */
@Composable
internal fun SittingDetail(
    detail: HistoryDetail,
    date: String?,
    formats: HistoryFormats,
    actions: SittingDetailActions,
    modifier: Modifier = Modifier,
) {
    val sitting = detail.sitting
    val book = sitting.book
    val isPlayable = book is HistoryBook.InLibrary && !book.isHeld
    Column(modifier.fillMaxWidth()) {
        DetailHeader(book)
        Spacer(Modifier.height(Spacing.lg))
        SittingSummary(sitting, date, formats)
        Spacer(Modifier.height(Spacing.lg))
        Timeline(detail.timeline, formats, onPlay = actions.onPlay.takeIf { isPlayable })
        Spacer(Modifier.height(Spacing.lg))
        when {
            isPlayable -> PlayButtons(sitting, actions.onPlay)
            book is HistoryBook.InLibrary -> HeldNote()
        }
        val openBookHistory = actions.onOpenBookHistory
        if (book is HistoryBook.InLibrary && openBookHistory != null) {
            TextButton(
                onClick = { openBookHistory(book.bookId) },
                modifier =
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = Spacing.md)
                        .heightIn(min = MinTouchTarget),
            ) {
                Text(stringResource(Res.string.history_all_for_book), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun DetailHeader(book: HistoryBook) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HistoryCover(book, DetailCoverSize)
        Column(Modifier.weight(1f)) {
            Text(
                text = book.displayTitle(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            (book as? HistoryBook.InLibrary)?.authorName?.let { author ->
                Text(
                    text = author,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** "Tuesday · 9:41–10:38 pm · 47m listened · 1.5×", then "On iPad". Large text gives each fact a line of its own. */
@Composable
private fun SittingSummary(
    sitting: HistorySitting,
    date: String?,
    formats: HistoryFormats,
) {
    val day = date?.let(formats::shortDay)
    val time = sitting.timeRange(formats)
    val listened = stringResource(Res.string.history_listened, listenedText(sitting.listenedMs))
    val spokenListened = stringResource(Res.string.history_listened, spokenListened(sitting.listenedMs))
    val speed = sitting.speedText()
    val spoken = listOfNotNull(day, time, spokenListened, speed).joinToString()
    val style = MaterialTheme.typography.bodyMedium.tabular
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(
            text =
                listOfNotNull(day, time, listened, speed)
                    .joinToString(if (isLargeFontScale()) "\n" else FACT_SEPARATOR),
            style = style,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
        )
        sitting.deviceLine()?.let { devices ->
            Text(
                text = devices,
                style = style,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics { contentDescription = devices },
            )
        }
    }
}

/** The sitting's places from start to end down a rail, each with a play button when [onPlay] is given. */
@Composable
private fun Timeline(
    points: List<TimelinePoint>,
    formats: HistoryFormats,
    onPlay: ((HistoryPlace) -> Unit)?,
) {
    val label = stringResource(Res.string.history_timeline_a11y)
    Column(Modifier.fillMaxWidth().semantics { contentDescription = label }) {
        points.forEachIndexed { index, point ->
            TimelineRow(
                point = point,
                formats = formats,
                isFirst = index == 0,
                isLast = index == points.lastIndex,
                onPlay = onPlay,
            )
        }
    }
}

@Composable
private fun TimelineRow(
    point: TimelinePoint,
    formats: HistoryFormats,
    isFirst: Boolean,
    isLast: Boolean,
    onPlay: ((HistoryPlace) -> Unit)?,
) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val end = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.outline
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TimelineRowHeight)
                .drawBehind {
                    drawRail(
                        line = line,
                        dot = if (isFirst || isLast) end else ring,
                        isFirst = isFirst,
                        isLast = isLast,
                    )
                }.padding(start = TimelineTextStart),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).padding(vertical = Spacing.xs).semantics(mergeDescendants = true) {},
        ) {
            Text(
                text = point.title(),
                style = MaterialTheme.typography.bodyLarge.tabular,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text =
                    listOfNotNull(point.placeLine(), point.atMs?.let(formats.clockTime))
                        .joinToString(if (isLargeFontScale()) "\n" else FACT_SEPARATOR),
                style = MaterialTheme.typography.bodyMedium.tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onPlay != null) PlayPlaceButton(point.place, onPlay)
    }
}

/** A row's piece of the rail, and its dot: filled where the sitting began and ended, a ring between. */
private fun DrawScope.drawRail(
    line: Color,
    dot: Color,
    isFirst: Boolean,
    isLast: Boolean,
) {
    val fromStart = RailCentre.toPx()
    val centre = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - fromStart else fromStart, center.y)
    val radius = DotSize.toPx() / 2
    val stroke = RailWidth.toPx()

    fun drawPiece(
        from: Offset,
        to: Offset,
    ) = drawLine(color = line, start = from, end = to, strokeWidth = stroke)

    if (!isFirst) drawPiece(Offset(centre.x, 0f), centre.copy(y = centre.y - radius))
    if (!isLast) drawPiece(centre.copy(y = centre.y + radius), Offset(centre.x, size.height))
    if (isFirst || isLast) {
        drawCircle(dot, radius, centre)
    } else {
        drawCircle(color = dot, radius = radius - stroke / 2, center = centre, style = Stroke(stroke))
    }
}

/** "Started here", "Paused 6 min", "Skipped to Ch 13 · 0:00", "Stopped here". */
@Composable
private fun TimelinePoint.title(): String =
    when (this) {
        is TimelinePoint.Started -> stringResource(Res.string.history_started_here)
        is TimelinePoint.Paused -> stringResource(Res.string.history_paused, pauseText(lengthMs))
        is TimelinePoint.Skipped -> stringResource(Res.string.history_skipped_to, placeText(place).onOneLine())
        is TimelinePoint.Stopped -> stringResource(Res.string.history_stopped_here)
    }

/** "6 min" under an hour, as a pause is spoken of; longer or shorter ones as any other length. */
@Composable
private fun pauseText(ms: Long): String {
    val minutes = (ms / MINUTE_MS).toInt()
    return if (minutes in 1 until MINUTES_PER_HOUR) {
        stringResource(Res.string.history_paused_minutes, minutes)
    } else {
        listenedText(ms)
    }
}

/** Where it happened: for a skip, the place it left. */
@Composable
private fun TimelinePoint.placeLine(): String =
    if (this is TimelinePoint.Skipped) {
        stringResource(Res.string.history_skipped_from, placeText(from))
    } else {
        placeText(place)
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlayPlaceButton(
    place: HistoryPlace,
    onPlay: (HistoryPlace) -> Unit,
) {
    val haptics = LocalHaptics.current
    FilledIconButton(
        onClick = {
            haptics.press()
            onPlay(place)
        },
        shapes = IconButtonDefaults.shapes(),
        colors =
            IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        modifier = Modifier.size(PlayCircleSize),
    ) {
        Icon(
            imageVector = ListenUpIcons.PlayArrowFilled,
            contentDescription = playFromLabel(place),
            modifier = Modifier.size(PlayIconSize),
        )
    }
}

@Composable
private fun PlayButtons(
    sitting: HistorySitting,
    onPlay: (HistoryPlace) -> Unit,
) {
    val haptics = LocalHaptics.current
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        ListenUpButton(
            text = stringResource(Res.string.history_play_from_stopped),
            onClick = { onPlay(sitting.to) },
            leadingIcon = ListenUpIcons.PlayArrowFilled,
        )
        FilledTonalButton(
            onClick = {
                haptics.press()
                onPlay(sitting.from)
            },
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().heightIn(min = DetailButtonHeight),
        ) {
            Text(
                text = stringResource(Res.string.history_play_from_started),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun HeldNote() {
    Text(
        text = stringResource(Res.string.history_book_held),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val MINUTES_PER_HOUR = 60
