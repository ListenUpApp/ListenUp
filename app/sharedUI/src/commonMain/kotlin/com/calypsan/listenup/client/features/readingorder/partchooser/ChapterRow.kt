package com.calypsan.listenup.client.features.readingorder.partchooser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.TonalLabel
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.readingorder.ChooserChapterUi
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_chooser_first_chapter
import listenup.composeapp.generated.resources.part_chooser_first_mark
import listenup.composeapp.generated.resources.part_chooser_last_chapter
import listenup.composeapp.generated.resources.part_chooser_last_mark
import listenup.composeapp.generated.resources.part_chooser_make_first_a11y
import listenup.composeapp.generated.resources.part_chooser_make_last_a11y
import org.jetbrains.compose.resources.stringResource

/**
 * One chapter to choose. The chosen ones join into one block, whose first and last say so.
 *
 * @param end which end of the part this chapter is, or null for neither.
 * @param becomes which end a tap makes it.
 * @param total the number of the book's last numbered chapter, for a screen reader.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChapterRow(
    chapter: ChooserChapterUi,
    end: PartEnd?,
    becomes: PartEnd,
    total: Int?,
    focus: FocusRequester,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val colors = MaterialTheme.colorScheme
    val spoken = chapter.spoken(total)
    val spokenEnd = end?.let { stringResource(it.label) }
    val tap = stringResource(becomes.tapLabel)
    FlowRow(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(blockShape(end))
                .background(if (chapter.isInPart) colors.primaryContainer else Color.Transparent)
                .focusRequester(focus)
                // In touch mode too, where a button takes none: a screen reader's focus is sent here.
                .focusProperties { canFocus = true }
                .selectable(selected = chapter.isInPart, role = Role.Button) {
                    haptics.selectionTick()
                    onPick()
                }.semantics {
                    contentDescription = spoken
                    spokenEnd?.let { stateDescription = it }
                    onClick(label = tap, action = null)
                }.heightIn(min = ROW_HEIGHT)
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = chapter.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (chapter.isInPart) colors.onPrimaryContainer else colors.onSurface,
            )
            Text(
                text = chapter.detail(),
                style = MaterialTheme.typography.bodySmall,
                color = if (chapter.isInPart) colors.onPrimaryContainer else colors.onSurfaceVariant,
            )
        }
        if (end != null) EndMark(end)
    }
}

@Composable
private fun EndMark(end: PartEnd) {
    TonalLabel(
        label =
            stringResource(
                if (end == PartEnd.First) Res.string.part_chooser_first_mark else Res.string.part_chooser_last_mark,
            ),
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    )
}

/** "First chapter" or "Last chapter". */
internal val PartEnd.label
    get() = if (this == PartEnd.First) Res.string.part_chooser_first_chapter else Res.string.part_chooser_last_chapter

private val PartEnd.tapLabel
    get() =
        if (this == PartEnd.First) {
            Res.string.part_chooser_make_first_a11y
        } else {
            Res.string.part_chooser_make_last_a11y
        }

/** The block of chosen chapters is round where it begins and ends. */
private fun blockShape(end: PartEnd?): Shape =
    when (end) {
        PartEnd.First -> RoundedCornerShape(topStart = OUTER, topEnd = OUTER, bottomEnd = INNER, bottomStart = INNER)
        PartEnd.Last -> RoundedCornerShape(topStart = INNER, topEnd = INNER, bottomEnd = OUTER, bottomStart = OUTER)
        null -> RoundedCornerShape(INNER)
    }

private val ROW_HEIGHT = 56.dp
private val OUTER = 20.dp
private val INNER = 4.dp
