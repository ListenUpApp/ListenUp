package com.calypsan.listenup.client.features.nowplaying.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.features.bookdetail.components.BookHeading
import com.calypsan.listenup.client.features.bookdetail.components.PartRule
import com.calypsan.listenup.client.features.bookdetail.components.PartWords
import com.calypsan.listenup.client.features.bookdetail.components.spoken
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow as ChapterRowState

/**
 * One chapter of the player's list, under the headings of the book and the part that begin with it, drawn as the book
 * page draws them. They are one item of the list, so a chapter's place in it stays its index. A part whose opening
 * chapter goes by its name has no row under its heading: the heading plays that chapter, and is the current row while
 * it plays.
 *
 * @param isOmnibus Whether the audiobook holds several books, which makes its parts' names a size smaller.
 * @param playingLeft As [PlayerChapterRow]'s; null on every row but the current one.
 * @param chapterFraction As [PlayerChapterRow]'s.
 * @param leaves As [PlayerChapterRow]'s.
 * @param modifier For the row that is tapped, not the headings over it.
 */
@Composable
internal fun PlayerChapterItem(
    chapter: ChapterRowState,
    isOmnibus: Boolean,
    isCurrent: Boolean,
    playingLeft: (() -> Duration)?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    chapterFraction: (() -> Float)? = null,
    leaves: String? = null,
) {
    val isFirst = chapter.index == 0
    val part = chapter.part
    // The first heading adds no space of its own, and the list's title is right above it.
    val opensTheList = isFirst && (chapter.book != null || part != null)
    Column(Modifier.fillMaxWidth().padding(top = if (opensTheList) Spacing.md else 0.dp)) {
        chapter.book?.let { BookHeading(it.title, isFirst) }
        if (part != null) PartRule(isFirst = isFirst && chapter.book == null, isOmnibus = isOmnibus)
        if (part?.mergedTrack != null) {
            PlayerPartRow(
                part = part,
                isOmnibus = isOmnibus,
                isCurrent = isCurrent,
                playingLeft = playingLeft,
                chapterFraction = chapterFraction,
                onClick = onClick,
                modifier = modifier,
                leaves = leaves,
            )
        } else {
            if (part != null) {
                val spoken = part.spoken()
                PartWords(
                    part = part,
                    isOmnibus = isOmnibus,
                    plays = false,
                    modifier =
                        Modifier
                            .clearAndSetSemantics {
                                heading()
                                contentDescription = spoken
                            }.padding(start = Spacing.md, end = Spacing.md, top = 14.dp, bottom = 6.dp),
                )
            }
            PlayerChapterRow(
                number = chapter.number,
                title = chapter.title,
                durationLabel = DurationFormatter.playbackClock(chapter.durationMs.milliseconds),
                isCurrent = isCurrent,
                playingLeft = playingLeft,
                onClick = onClick,
                modifier = modifier,
                chapterFraction = chapterFraction,
                leaves = leaves,
            )
        }
    }
}

/** A part's heading that is its opening chapter's row too. */
@Composable
private fun PlayerPartRow(
    part: ChapterOutlineRow.PartHeader,
    isOmnibus: Boolean,
    isCurrent: Boolean,
    playingLeft: (() -> Duration)?,
    chapterFraction: (() -> Float)?,
    onClick: () -> Unit,
    modifier: Modifier,
    leaves: String?,
) {
    val haptics = LocalHaptics.current
    val colors = MaterialTheme.colorScheme
    val left = if (isCurrent) playingLeft?.invoke() else null
    val plays = if (left == null) part.spoken() else currentChapterLabel(null, part.title, spokenDuration(left))
    val spoken = leavingLabel(plays, leaves)
    val ink = if (isCurrent) colors.onPrimary else colors.onSurface
    Column(
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .clip(MaterialTheme.shapes.large)
                .background(if (isCurrent) colors.primary else Color.Transparent)
                .semantics(mergeDescendants = true) {
                    heading()
                    contentDescription = spoken
                    selected = isCurrent
                }.clickable(role = Role.Button) {
                    haptics.press()
                    onClick()
                }.heightIn(min = 56.dp)
                .padding(horizontal = Spacing.md, vertical = 8.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            PartWords(
                part = part,
                isOmnibus = isOmnibus,
                plays = !isCurrent,
                quiet = if (isCurrent) colors.onPrimary else colors.onSurfaceVariant,
            )
            if (left != null) {
                PlayingLine(
                    left = shortDuration(left.inWholeMilliseconds),
                    chapterFraction = chapterFraction,
                    ink = ink,
                )
            }
        }
    }
}
