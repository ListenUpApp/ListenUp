package com.calypsan.listenup.client.features.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.calypsan.listenup.client.design.components.SettingToggleRow
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.settings_assistant_access
import listenup.composeapp.generated.resources.settings_assistant_access_subtitle
import org.jetbrains.compose.resources.stringResource

/**
 * What Settings › Account's "Let assistants use ListenUp" row shows: the stored switch, or null to leave the row out,
 * where the device can't host assistant functions ([deviceHostsAssistants] false) or until the choice is known.
 */
internal fun assistantAccessRowValue(
    deviceHostsAssistants: Boolean,
    stored: Boolean?,
): Boolean? = stored.takeIf { deviceHostsAssistants }

/**
 * "Let assistants use ListenUp", in Account's primary accent: the description is the same on and off, and a tap
 * turns it on or off at once, with no confirmation.
 */
@Composable
internal fun AssistantAccessRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingToggleRow(
        modifier = modifier,
        icon = ListenUpIcons.AutoAwesome,
        accent = MaterialTheme.colorScheme.primary,
        title = stringResource(Res.string.settings_assistant_access),
        anchor = SettingId.ASSISTANT_ACCESS,
        subtitle = stringResource(Res.string.settings_assistant_access_subtitle),
        checked = checked,
        onCheckedChange = onCheckedChange,
    )
}
