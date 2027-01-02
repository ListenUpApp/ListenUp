package com.calypsan.listenup.client.features.readingorder.partchooser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ExpressiveCheckbox
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.switchRow
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.seriesdetail.components.META_SEPARATOR
import com.calypsan.listenup.client.presentation.readingorder.ChooserStoryUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.admin_inbox_select_all
import listenup.composeapp.generated.resources.common_add
import listenup.composeapp.generated.resources.part_chapters_short
import listenup.composeapp.generated.resources.part_chooser_parts_title
import listenup.composeapp.generated.resources.part_chooser_select_none
import listenup.composeapp.generated.resources.part_chooser_stories
import listenup.composeapp.generated.resources.part_chooser_stories_one
import listenup.composeapp.generated.resources.part_chooser_take_out
import listenup.composeapp.generated.resources.part_chooser_take_out_detail
import listenup.composeapp.generated.resources.part_chooser_use
import listenup.composeapp.generated.resources.part_chooser_use_count
import listenup.composeapp.generated.resources.part_chooser_use_count_one
import listenup.composeapp.generated.resources.part_chooser_yourself
import listenup.composeapp.generated.resources.part_chooser_yourself_detail
import listenup.composeapp.generated.resources.series_order_add_parts
import listenup.composeapp.generated.resources.series_order_add_parts_one
import org.jetbrains.compose.resources.stringResource

/** The stories of a collection, to take whole ones as parts, or all of them in the book's place. */
@Composable
internal fun StoriesPage(
    state: PartChooserUiState.Stories,
    onEvent: (PartChooserEvent) -> Unit,
    onBack: () -> Unit,
) {
    ChooserLayout(
        list = rememberLazyListState(),
        topBar = {
            ChooserBar(
                title = stringResource(Res.string.part_chooser_parts_title),
                stepsBack = state.stepsBack,
                onBack = onBack,
            )
        },
        above = {},
        controls = {
            state.bookLeaves?.let { leaves -> TakeBookOut(leaves) { onEvent(PartChooserEvent.TakeBookOut(it)) } }
        },
        finish = {
            ListenUpButton(
                text = finishLabel(state.purpose, state.chosenCount),
                onClick = { onEvent(PartChooserEvent.Done) },
                enabled = state.canFinish || state.isSaving,
                isLoading = state.isSaving,
            )
        },
    ) {
        item(key = "yourself", contentType = "yourself") {
            ChooseYourself(onClick = { onEvent(PartChooserEvent.ChooseChapters) })
        }
        item(key = "heading", contentType = "heading") {
            val all = state.chosenCount == state.stories.size
            StoriesHeading(
                count = state.stories.size,
                isAllChosen = all,
                onSelectAll = { onEvent(PartChooserEvent.SelectAllStories(!all)) },
            )
        }
        items(state.stories, key = { it.index }, contentType = { "story" }) { story ->
            StoryRow(story, onToggle = { onEvent(PartChooserEvent.ToggleStory(story.index)) })
        }
    }
}

/** "Add 9 parts", or "Use 2 parts" where they go back to the list of books to add. */
@Composable
private fun finishLabel(
    purpose: PartChooserPurpose,
    count: Int,
): String {
    val isUse = purpose == PartChooserPurpose.Use
    return when {
        count == 0 -> stringResource(if (isUse) Res.string.part_chooser_use else Res.string.common_add)
        isUse && count == 1 -> stringResource(Res.string.part_chooser_use_count_one)
        isUse -> stringResource(Res.string.part_chooser_use_count, count)
        count == 1 -> stringResource(Res.string.series_order_add_parts_one)
        else -> stringResource(Res.string.series_order_add_parts, count)
    }
}

@Composable
private fun ChooseYourself(onClick: () -> Unit) {
    val haptics = LocalHaptics.current
    ChoiceRow(
        title = stringResource(Res.string.part_chooser_yourself),
        detail = stringResource(Res.string.part_chooser_yourself_detail),
        modifier =
            Modifier.clickable(role = Role.Button) {
                haptics.press()
                onClick()
            },
    ) {
        Icon(
            ListenUpIcons.FormatListNumbered,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoriesHeading(
    count: Int,
    isAllChosen: Boolean,
    onSelectAll: () -> Unit,
) {
    val haptics = LocalHaptics.current
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text =
                if (count == 1) {
                    stringResource(Res.string.part_chooser_stories_one)
                } else {
                    stringResource(Res.string.part_chooser_stories, count)
                },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        TextButton(
            onClick = {
                haptics.selectionTick()
                onSelectAll()
            },
        ) {
            Text(
                stringResource(
                    if (isAllChosen) Res.string.part_chooser_select_none else Res.string.admin_inbox_select_all,
                ),
            )
        }
    }
}

@Composable
private fun StoryRow(
    story: ChooserStoryUi,
    onToggle: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val chapters = story.chapters?.let { stringResource(Res.string.part_chapters_short, it.label) }
    ChoiceRow(
        title = story.name,
        detail = listOfNotNull(chapters, shortDuration(story.durationMs)).joinToString(META_SEPARATOR),
        modifier =
            Modifier.toggleable(value = story.isChosen, role = Role.Checkbox) { isChosen ->
                haptics.toggle(isChosen)
                onToggle()
            },
    ) {
        // The row is the checkbox; this is its picture.
        ExpressiveCheckbox(checked = story.isChosen)
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .then(modifier)
                .heightIn(min = ROW_HEIGHT)
                .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Whether the parts take the whole book's place in the order, or stand behind it. */
@Composable
private fun TakeBookOut(
    leaves: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .switchRow(checked = leaves, haptics = LocalHaptics.current, onCheckedChange = onChange)
                .heightIn(min = ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.part_chooser_take_out),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(Res.string.part_chooser_take_out_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = leaves, onCheckedChange = null)
    }
}

private val ROW_HEIGHT = 56.dp
