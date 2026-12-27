package com.calypsan.listenup.client.features.chaptereditor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.design.components.DISABLED_CONTENT_ALPHA
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.components.ExplainedName
import com.calypsan.listenup.client.design.components.ExplainedOption
import com.calypsan.listenup.client.design.components.UnavailableReason
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.presentation.chaptereditor.TrackBelow
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.chapter_editor_track_below
import listenup.composeapp.generated.resources.chapter_editor_track_below_automatic
import listenup.composeapp.generated.resources.chapter_editor_track_below_keep
import listenup.composeapp.generated.resources.chapter_editor_track_below_merge
import listenup.composeapp.generated.resources.chapter_editor_track_below_names_differ
import listenup.composeapp.generated.resources.chapter_editor_track_below_names_match
import listenup.composeapp.generated.resources.chapter_editor_track_below_note
import listenup.composeapp.generated.resources.server_support_learn_more
import org.jetbrains.compose.resources.stringResource

private val OPTION_MIN_HEIGHT = 56.dp

/**
 * "Track below": whether the chapter that opens a part is shown as its header. Automatic goes by the names and is also
 * the way back from the other two.
 *
 * @param trackBelow what is set, and what it comes to with the name as typed so far.
 * @param partOpenings whether the server can keep a choice. While it can't, the ones not in force are grayed, with the
 *   reason under them.
 */
@Composable
internal fun TrackBelowChoice(
    trackBelow: TrackBelow,
    partOpenings: FeatureAvailability,
    onChoose: (PartOpening) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.chapter_editor_track_below),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(bottom = Spacing.xs).semantics { heading() },
        )
        Column(Modifier.selectableGroup()) {
            PartOpening.entries.forEach { choice ->
                TrackBelowOption(
                    label = choice.label(),
                    detail = if (choice == PartOpening.AUTOMATIC) trackBelow.namesLine() else null,
                    isSelected = choice == trackBelow.choice,
                    isEnabled = partOpenings.isAvailable,
                    onClick = { onChoose(choice) },
                )
            }
        }
        ExplainedOption(name = ExplainedName.MergingByHand, availability = partOpenings) { explain ->
            if (explain != null) NeedsNewerServerRow(partOpenings, explain)
        }
        Text(
            text = stringResource(Res.string.chapter_editor_track_below_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm),
        )
    }
}

@Composable
private fun TrackBelowOption(
    label: String,
    detail: String?,
    isSelected: Boolean,
    isEnabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    val ink = if (isSelected) colors.onSecondaryContainer else colors.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(if (isSelected) colors.secondaryContainer else Color.Transparent)
            .selectable(selected = isSelected, enabled = isEnabled, role = Role.RadioButton) {
                haptics.selectionTick()
                onClick()
            }.heightIn(min = OPTION_MIN_HEIGHT)
            .alpha(if (isEnabled || isSelected) 1f else DISABLED_CONTENT_ALPHA)
            .padding(horizontal = 12.dp, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The row is the radio button; this is its picture.
        RadioButton(selected = isSelected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge, color = ink)
            detail?.let { Text(text = it, style = MaterialTheme.typography.bodySmall, color = ink) }
        }
    }
}

/** Why the two choices are gray, and the way to read more: a disabled row can't be tapped itself. */
@Composable
private fun NeedsNewerServerRow(
    availability: FeatureAvailability,
    onExplain: () -> Unit,
) {
    val haptics = LocalHaptics.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(
                onClickLabel = stringResource(Res.string.server_support_learn_more),
                role = Role.Button,
            ) {
                haptics.press()
                onExplain()
            }.heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = ListenUpIcons.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        UnavailableReason(availability)
    }
}

@Composable
private fun PartOpening.label(): String =
    stringResource(
        when (this) {
            PartOpening.AUTOMATIC -> Res.string.chapter_editor_track_below_automatic
            PartOpening.MERGED -> Res.string.chapter_editor_track_below_merge
            PartOpening.SEPARATE -> Res.string.chapter_editor_track_below_keep
        },
    )

/** What Automatic does, and whether it does it here. */
@Composable
private fun TrackBelow.namesLine(): String =
    stringResource(
        if (namesMatch) {
            Res.string.chapter_editor_track_below_names_match
        } else {
            Res.string.chapter_editor_track_below_names_differ
        },
    )
