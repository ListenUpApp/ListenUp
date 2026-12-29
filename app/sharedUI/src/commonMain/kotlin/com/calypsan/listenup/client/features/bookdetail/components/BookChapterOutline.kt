package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.design.util.bleedHorizontally
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReadership
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.GroupedChapters
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_chapter_count
import listenup.composeapp.generated.resources.book_detail_chapter_count_one
import listenup.composeapp.generated.resources.book_detail_part_summary
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReaders
import listenup.composeapp.generated.resources.book_detail_part_play_a11y
import com.calypsan.listenup.client.design.MinTouchTarget

/** The divider's rule: heavy enough to read as a break while the list flings past. */
private val PartRuleThickness = 2.dp

/** The space above a part divider: with the list's own 4 dp gap, the board's 28 dp. */
private val PartSpaceAbove = 24.dp

/** Inside an omnibus a part is one tier down, so it takes less room than the book above it. */
private val OmnibusPartSpaceAbove = 16.dp

/** The space above a Book heading: what separates one book of an omnibus from the next. */
private val BookSpaceAbove = 36.dp

/** What a chapter row needs to play. */
internal data class ChapterPlayback(
    val canPlay: Boolean,
    val onPlayFromChapter: (Long) -> Unit,
)

/**
 * A marked book's chapters: the collapsed window, or with [expanded] the whole outline. A part is a
 * divider above its chapters and a Book marker a heading above its parts. A part whose opening chapter
 * has its name is a button that plays it, and holds that chapter's readers. Which rows exist is the
 * outline's answer, so this only draws: a chapter row's index reaches its entry in [chapters].
 *
 * Everyone reading sits on their chapter's row, or on the header it is shown as ([readership]).
 */
@Composable
internal fun BookChapterOutline(
    grouped: GroupedChapters,
    chapters: List<ChapterUiModel>,
    expanded: Boolean,
    playback: ChapterPlayback,
    readership: ChapterReadership = ChapterReadership.None,
) {
    val rows = if (expanded) grouped.rows else grouped.previewRows
    val isOmnibus = remember(grouped) { grouped.rows.any { it is ChapterOutlineRow.BookHeader } }

    rows.forEachIndexed { position, row ->
        // The card's header already sets the first line apart: it needs no space of its own.
        val isFirst = position == 0
        when (row) {
            is ChapterOutlineRow.BookHeader -> {
                key("book-${row.chapterId}") { BookHeading(row.title, isFirst) }
            }

            is ChapterOutlineRow.PartHeader -> {
                key("part-${row.chapterId}") {
                    PartDivider(
                        part = row,
                        isFirst = isFirst,
                        isOmnibus = isOmnibus,
                        playback = playback,
                        readers = row.mergedTrack?.let { readership.onChapter(it.chapter.id) },
                    )
                }
            }

            is ChapterOutlineRow.ChapterRow -> {
                chapters.getOrNull(row.index)?.let { chapter ->
                    key(chapter.id) {
                        ChapterRow(
                            chapter = chapter,
                            number = row.number,
                            canPlay = playback.canPlay,
                            onPlayFromChapter = playback.onPlayFromChapter,
                            readers = readership.onChapter(chapter.id),
                        )
                    }
                }
            }
        }
    }
}

/** A Book marker: a heading one tier above its parts, set apart by space rather than a rule. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BookHeading(
    title: String,
    isFirst: Boolean,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.headlineSmallEmphasized,
        modifier =
            Modifier
                .padding(top = if (isFirst) 0.dp else BookSpaceAbove)
                .padding(horizontal = 12.dp)
                .padding(bottom = 4.dp)
                .semantics { heading() },
    )
}

/**
 * Where a part begins: space, a rule across the whole card, then the title with "13 chapters · 5h 16m" under it. A
 * heading, read as one sentence: "Part IV: Landfall, 13 chapters, 5 hours 16 minutes". When the part has a merged track
 * the heading is a button too, with a play mark after the name, and says "Play from Part IV: Landfall, …".
 */
@Composable
private fun PartDivider(
    part: ChapterOutlineRow.PartHeader,
    isFirst: Boolean,
    isOmnibus: Boolean,
    playback: ChapterPlayback,
    readers: ChapterReaders?,
) {
    val spoken = part.spoken()
    val merged = part.mergedTrack
    val behaviour =
        if (merged == null) {
            Modifier.clearAndSetSemantics {
                heading()
                contentDescription = spoken
            }
        } else {
            Modifier.playsFromPart(
                label = stringResource(Res.string.book_detail_part_play_a11y, part.title),
                description = withReaders(spoken, readers),
                isEnabled = playback.canPlay,
                onPlay = { playback.onPlayFromChapter(merged.chapter.startTime) },
            )
        }
    Column(modifier = Modifier.fillMaxWidth()) {
        PartRule(isFirst = isFirst, isOmnibus = isOmnibus, modifier = Modifier.bleedHorizontally(ChaptersCardInset))
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MinTouchTarget)
                    .clip(MaterialTheme.shapes.medium)
                    .then(behaviour)
                    .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PartWords(part = part, isOmnibus = isOmnibus, plays = merged != null, modifier = Modifier.weight(1f))
            readers?.let { here ->
                ChapterReaderStack(readers = here, ringColor = MaterialTheme.colorScheme.surfaceContainerLow)
            }
        }
    }
}

/** The rule a part begins with, and the space over it. */
@Composable
internal fun PartRule(
    isFirst: Boolean,
    isOmnibus: Boolean,
    modifier: Modifier = Modifier,
) {
    val spaceAbove: Dp =
        when {
            isFirst -> 0.dp
            isOmnibus -> OmnibusPartSpaceAbove
            else -> PartSpaceAbove
        }
    HorizontalDivider(
        modifier = Modifier.padding(top = spaceAbove).then(modifier),
        thickness = PartRuleThickness,
        color = MaterialTheme.colorScheme.outline,
    )
}

/** A part's name, with a play mark when it [plays] its own track, over "13 chapters · 5h 16m" in the [quiet] colour. */
@Composable
internal fun PartWords(
    part: ChapterOutlineRow.PartHeader,
    isOmnibus: Boolean,
    plays: Boolean,
    modifier: Modifier = Modifier,
    quiet: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        PartName(part.title, isOmnibus = isOmnibus, plays = plays)
        Text(text = part.summary(), style = MaterialTheme.typography.bodyMedium, color = quiet)
    }
}

/** "13 chapters · 5h 16m", what a part's heading says under its name; its length alone when it has no chapters under it. */
@Composable
internal fun ChapterOutlineRow.PartHeader.summary(): String {
    val length = DurationFormatter.hoursMinutes(durationMs.milliseconds)
    if (chapterCount == 0) return length
    return stringResource(Res.string.book_detail_part_summary, chapterCount(chapterCount), length)
}

/** "Part IV: Landfall, 13 chapters, 5 hours 16 minutes", led by "Play from" when the heading plays the part's own track. */
@Composable
internal fun ChapterOutlineRow.PartHeader.spoken(): String =
    listOfNotNull(
        if (mergedTrack == null) title else stringResource(Res.string.book_detail_part_play_a11y, title),
        if (chapterCount == 0) null else chapterCount(chapterCount),
        spokenDuration(durationMs.milliseconds),
    ).joinToString(", ")

/** A heading that is also one button: TalkBack stops on it once, for both. */
@Composable
private fun Modifier.playsFromPart(
    label: String,
    description: String,
    isEnabled: Boolean,
    onPlay: () -> Unit,
): Modifier {
    val haptics = LocalHaptics.current
    val play = {
        haptics.press()
        onPlay()
    }
    return clickable(enabled = isEnabled, role = Role.Button, onClickLabel = label, onClick = play)
        .clearAndSetSemantics {
            heading()
            contentDescription = description
            role = Role.Button
            if (isEnabled) {
                onClick(label) {
                    play()
                    true
                }
            } else {
                disabled()
            }
        }
}

/**
 * The part's name in full, however many lines it takes. A part that [plays] has its play mark set in the text, after a
 * no-break space, so the mark never stands on a line without the last word, and grows with the text.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PartName(
    title: String,
    isOmnibus: Boolean,
    plays: Boolean,
) {
    val style =
        if (isOmnibus) {
            MaterialTheme.typography.titleMediumEmphasized
        } else {
            MaterialTheme.typography.titleLargeEmphasized
        }
    if (!plays) {
        Text(text = title, style = style)
        return
    }
    val name =
        remember(title) {
            buildAnnotatedString {
                append(title.trimEnd())
                append(NO_BREAK_SPACE)
                appendInlineContent(PLAY_MARK)
            }
        }
    val mark =
        InlineTextContent(Placeholder(PlayMarkSize, PlayMarkSize, PlaceholderVerticalAlign.TextCenter)) {
            Icon(
                imageVector = ListenUpIcons.PlayArrowFilled,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxSize(),
            )
        }
    Text(text = name, style = style, inlineContent = mapOf(PLAY_MARK to mark))
}

private const val PLAY_MARK = "play"

private const val NO_BREAK_SPACE = '\u00A0'

/** In sp, so the mark grows with the name. */
private val PlayMarkSize = 24.sp

@Composable
private fun chapterCount(count: Int): String =
    if (count == 1) {
        stringResource(Res.string.book_detail_chapter_count_one)
    } else {
        stringResource(Res.string.book_detail_chapter_count, count)
    }
