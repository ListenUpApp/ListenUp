package com.calypsan.listenup.client.features.auth.components

import com.calypsan.listenup.client.features.devicesignin.remoteFocusRing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.auth_change_server
import org.jetbrains.compose.resources.stringResource

/** The way from a server's own forms back to choosing one. */
@Composable
internal fun ChangeServerButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val haptics = LocalHaptics.current
    FilledTonalButton(
        onClick = {
            haptics.press()
            onClick()
        },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(52.dp).remoteFocusRing(corner = 28.dp),
    ) {
        Icon(ListenUpIcons.Dns, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.auth_change_server))
    }
}
