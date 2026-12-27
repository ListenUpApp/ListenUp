package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.server_support_learn_more
import listenup.composeapp.generated.resources.server_support_state_off
import listenup.composeapp.generated.resources.server_support_state_on
import org.jetbrains.compose.resources.stringResource

/**
 * A yes-or-no choice in a form with a Save button: a checkbox, its [label], and what it means under that. A setting
 * that takes effect at once is a [SettingToggleRow] instead (m3.material.io/components/switch/guidelines).
 *
 * The whole row is the checkbox, one stop for TalkBack: name, state, then [supportingText]. That text stays at full
 * contrast while the box is off limits, and is read out when it changes under the reader's finger.
 *
 * @param onExplain Set while the choice can't be made: the box and its label fade, and a tap explains instead.
 */
@Composable
fun CheckboxRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    onExplain: (() -> Unit)? = null,
) {
    val haptics = LocalHaptics.current
    val emphasis = if (onExplain == null) 1f else DISABLED_CONTENT_ALPHA
    val state = stringResource(if (checked) Res.string.server_support_state_on else Res.string.server_support_state_off)
    val learnMore = stringResource(Res.string.server_support_learn_more)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (onExplain == null) {
                        Modifier.toggleable(value = checked, role = Role.Checkbox) { on ->
                            haptics.toggle(on = on)
                            onCheckedChange(on)
                        }
                    } else {
                        Modifier
                            .clickable(onClickLabel = learnMore, role = Role.Button) {
                                haptics.press()
                                onExplain()
                            }.semantics { stateDescription = state }
                    },
                ).heightIn(min = 48.dp)
                .padding(vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        // The box keeps to the label's first line when the text under it wraps.
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.alpha(emphasis),
        )
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs), modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.alpha(emphasis),
            )
            supportingText?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}
