package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.components.SegmentGap
import com.calypsan.listenup.client.design.components.segmentColor
import com.calypsan.listenup.client.design.components.segmentShape
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isLargeFontScale
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.HistorySitting
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_collapse
import listenup.composeapp.generated.resources.common_collapsed
import listenup.composeapp.generated.resources.common_expand
import listenup.composeapp.generated.resources.common_expanded
import listenup.composeapp.generated.resources.history_brief_plays
import listenup.composeapp.generated.resources.history_brief_plays_one
import listenup.composeapp.generated.resources.history_brief_row_a11y
import listenup.composeapp.generated.resources.history_row_a11y
import org.jetbrains.compose.resources.stringResource

/** A sitting's cover, and the width a brief play's smaller one is centred in. */
internal val RowCoverSize = 56.dp

private val BriefCoverSize = 36.dp
private val RowHeightWithCover = 88.dp
private val RowHeightWithoutCover = 64.dp
private val BriefRowHeight = 56.dp

/** How tall a [MonthMarker] stands at the default text size. */
internal val MonthMarkerHeight = 44.dp

/** Digits of one width, so times and totals line up down the list. */
internal val TextStyle.tabular: TextStyle get() = copy(fontFeatureSettings = "tnum")

/** The month its days belong to. It stays at the top while they scroll under it, so it fills its width. */
@Composable
internal fun MonthMarker(
    name: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = name,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { heading() }
                .background(MaterialTheme.colorScheme.surface)
                .heightIn(min = MonthMarkerHeight)
                .padding(start = Spacing.lg, top = Spacing.sm, end = Spacing.lg),
    )
}

/** A day's name and how long was listened to in it. */
@Composable
internal fun DayHeading(
    day: HistoryDay,
    formats: HistoryFormats,
    modifier: Modifier = Modifier,
) {
    val name = formats.dayHeading(day.date)
    val label = "$name, ${spokenListened(day.listenedMs)}"
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clearAndSetSemantics {
                    contentDescription = label
                    heading()
                }.heightIn(min = MinTouchTarget)
                .padding(start = Spacing.lg, top = Spacing.lg, end = Spacing.lg, bottom = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = listenedText(day.listenedMs),
            style = MaterialTheme.typography.labelLarge.tabular,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * One sitting. A book that is gone can't be opened, so its row is no button.
 *
 * @param isSelected whether it is the one open beside the list.
 * @param showsBook whether it says which book it was, which one book's own history doesn't.
 */
@Composable
internal fun SittingRow(
    sitting: HistorySitting,
    position: SegmentPosition,
    formats: HistoryFormats,
    isSelected: Boolean,
    showsBook: Boolean,
    onOpen: (key: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val time = sitting.timeRange(formats)
    val title = sitting.book.displayTitle()
    val spoken = spokenListened(sitting.listenedMs)
    val isOpenable = sitting.book is HistoryBook.InLibrary
    val label =
        if (isOpenable) stringResource(Res.string.history_row_a11y, title, time, spoken) else "$title, $time, $spoken"
    val lines = if (showsBook) listLines(sitting, time) else ownBookLines(sitting)
    val hint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val words: @Composable (Modifier) -> Unit = { wordsModifier ->
        SittingWords(
            title = if (showsBook) title else time,
            titleColor =
                when {
                    isSelected -> MaterialTheme.colorScheme.onSecondaryContainer
                    isOpenable -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            listenedMs = sitting.listenedMs,
            lines = lines,
            hint = hint,
            modifier = wordsModifier,
        )
    }
    val onClick = { onOpen(sitting.key) }
    HistorySegment(
        position = position,
        label = label,
        onClick = onClick.takeIf { isOpenable },
        minHeight = if (showsBook) RowHeightWithCover else RowHeightWithoutCover,
        isSelected = isSelected,
        modifier = modifier,
    ) {
        when {
            !showsBook -> {
                words(Modifier.fillMaxWidth())
            }

            // Beside a cover, large text has too little width left to say anything on one line.
            isLargeFontScale() -> {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    HistoryCover(sitting.book, RowCoverSize)
                    words(Modifier.fillMaxWidth())
                }
            }

            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                    HistoryCover(sitting.book, RowCoverSize)
                    words(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * When and how it was heard, then from where to where. Large text gives each fact a line of its own. Of a book that is
 * gone only the time is left to say.
 */
@Composable
private fun listLines(
    sitting: HistorySitting,
    time: String,
): List<String> {
    if (sitting.book is HistoryBook.Removed) return [time]
    return factLines([time] + sitting.circumstances()) + sitting.placeRange()
}

/** The lines of a row that leads with its time: from where to where, then how it was heard. */
@Composable
private fun ownBookLines(sitting: HistorySitting): List<String> =
    [sitting.placeRange()] + factLines(sitting.circumstances())

@Composable
private fun factLines(facts: List<String>): List<String> =
    if (isLargeFontScale() || facts.isEmpty()) facts else [facts.joinToString(FACT_SEPARATOR)]

@Composable
private fun SittingWords(
    title: String,
    titleColor: Color,
    listenedMs: Long,
    lines: List<String>,
    hint: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.tabular,
                color = titleColor,
                modifier = Modifier.weight(1f).alignByBaseline(),
            )
            Text(
                text = listenedText(listenedMs),
                style = MaterialTheme.typography.labelLarge.tabular,
                color = if (titleColor == hint) hint else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alignByBaseline(),
            )
        }
        lines.forEach { line ->
            Text(text = line, style = MaterialTheme.typography.bodyMedium.tabular, color = hint)
        }
    }
}

/** The line a day's brief plays are folded into. It unfolds them in place. */
@Composable
internal fun BriefPlaysRow(
    entry: HistoryEntry.BriefPlays,
    showsBook: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val label =
        if (entry.count == 1) {
            stringResource(Res.string.history_brief_plays_one)
        } else {
            stringResource(Res.string.history_brief_plays, entry.count)
        }
    val foldState = stringResource(if (entry.isExpanded) Res.string.common_expanded else Res.string.common_collapsed)
    val turn by animateFloatAsState(
        targetValue = if (entry.isExpanded) HALF_TURN else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "briefPlaysChevron",
    )
    Row(
        modifier =
            modifier
                .segment(entry.position, segmentColor)
                .clickable(
                    onClickLabel =
                        stringResource(if (entry.isExpanded) Res.string.common_collapse else Res.string.common_expand),
                    role = Role.Button,
                ) {
                    haptics.press()
                    onToggle()
                }.semantics { stateDescription = foldState }
                .heightIn(min = MinTouchTarget)
                .padding(start = briefTextStart(showsBook), end = Spacing.lg)
                .padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = ListenUpIcons.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(BriefChevronSize).graphicsLayer { rotationZ = turn },
        )
    }
}

/** One play of under a minute. */
@Composable
internal fun BriefPlayRow(
    sitting: HistorySitting,
    position: SegmentPosition,
    formats: HistoryFormats,
    isSelected: Boolean,
    showsBook: Boolean,
    onOpen: (key: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val time = formats.clockTime(sitting.startedAtMs)
    val title = sitting.book.displayTitle()
    val spoken = spokenListened(sitting.listenedMs)
    val isOpenable = sitting.book is HistoryBook.InLibrary
    val label =
        if (isOpenable) {
            stringResource(Res.string.history_brief_row_a11y, title, time, spoken)
        } else {
            "$title, $time, $spoken"
        }
    val content = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
    val hint = if (isSelected) content else MaterialTheme.colorScheme.onSurfaceVariant
    val length = listenedText(sitting.listenedMs)
    val onClick = { onOpen(sitting.key) }
    HistorySegment(
        position = position,
        label = label,
        onClick = onClick.takeIf { isOpenable },
        minHeight = BriefRowHeight,
        isSelected = isSelected,
        modifier = modifier,
        verticalPadding = Spacing.sm,
        contentPlacement = Arrangement.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showsBook) {
                Box(Modifier.width(RowCoverSize), contentAlignment = Alignment.Center) {
                    HistoryCover(sitting.book, BriefCoverSize)
                }
            }
            BriefWords(
                title = if (showsBook) title else time,
                facts = if (showsBook) [time, length] else [length],
                titleColor = if (isOpenable) content else hint,
                hint = hint,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** A brief play's title with its facts at the end of the line, or under it in large text. */
@Composable
private fun BriefWords(
    title: String,
    facts: List<String>,
    titleColor: Color,
    hint: Color,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.bodyMedium.tabular
    if (isLargeFontScale()) {
        Column(modifier) {
            Text(text = title, style = style, color = titleColor)
            Text(text = facts.joinToString(FACT_SEPARATOR), style = style, color = hint)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(text = title, style = style, color = titleColor, modifier = Modifier.weight(1f))
            Text(text = facts.joinToString(FACT_SEPARATOR), style = style, color = hint)
        }
    }
}

/**
 * One tonal segment of a day's rows, read by a screen reader as [label] alone.
 *
 * @param onClick what tapping it does, or null when it does nothing.
 */
@Composable
private fun HistorySegment(
    position: SegmentPosition,
    label: String,
    onClick: (() -> Unit)?,
    minHeight: Dp,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    verticalPadding: Dp = Spacing.md,
    contentPlacement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    val haptics = LocalHaptics.current
    val color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else segmentColor
    val tap =
        onClick?.let { open ->
            Modifier.clickable(role = Role.Button) {
                haptics.press()
                open()
            }
        } ?: Modifier.semantics(mergeDescendants = true) {}
    Box(
        modifier =
            modifier
                .segment(position, color)
                .then(tap)
                .semantics { if (isSelected) selected = true },
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = minHeight)
                    .clearAndSetSemantics { contentDescription = label }
                    .padding(horizontal = Spacing.lg, vertical = verticalPadding),
            verticalArrangement = contentPlacement,
            content = content,
        )
    }
}

/** The gap above a segment, its corners and its fill. */
@Composable
internal fun Modifier.segment(
    position: SegmentPosition,
    color: Color,
): Modifier =
    fillMaxWidth()
        .padding(top = if (position.index == 0) 0.dp else SegmentGap)
        .clip(segmentShape(position.index, position.count))
        .background(color)

/** The book's cover, or a book's outline where the cover is gone with the book. Its row says the title. */
@Composable
internal fun HistoryCover(
    book: HistoryBook,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val shape = if (size < RowCoverSize) MaterialTheme.shapes.extraSmall else MaterialTheme.shapes.small
    val frame = modifier.size(size).clip(shape)
    when (book) {
        is HistoryBook.InLibrary -> {
            BookCoverImage(
                bookId = book.bookId,
                coverPath = book.coverPath,
                contentDescription = null,
                title = book.title,
                author = book.authorName,
                coverHash = book.coverHash,
                modifier = frame,
            )
        }

        is HistoryBook.Removed -> {
            Box(
                modifier = frame.background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = ListenUpIcons.BookFilled,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Where a brief line's words start: under the titles of the rows above. */
private fun briefTextStart(showsBook: Boolean): Dp =
    if (showsBook) Spacing.lg + RowCoverSize + Spacing.lg else Spacing.lg

private val BriefChevronSize = 20.dp
private const val HALF_TURN = 180f
