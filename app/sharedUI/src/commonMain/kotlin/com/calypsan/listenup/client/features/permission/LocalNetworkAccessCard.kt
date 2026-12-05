package com.calypsan.listenup.client.features.permission

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.auth.components.AuthHelperCard
import com.calypsan.listenup.client.presentation.error.localized
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.connect_local_network_allow
import listenup.composeapp.generated.resources.connect_local_network_hint_android
import listenup.composeapp.generated.resources.connect_local_network_open_settings
import org.jetbrains.compose.resources.stringResource

/**
 * Explains that local network access is off and carries the action that turns it back on: the
 * permission dialog while the system will still show it, the app's Settings page once it won't.
 * The connect screen and Home both show it, so a signed-in user meets the same words and the same
 * fix as someone setting up.
 */
@Composable
internal fun LocalNetworkAccessCard(
    localNetwork: LocalNetworkPermissionRecovery,
    modifier: Modifier = Modifier,
) {
    val explanation = ServerConnectError.LocalNetworkPermissionDenied().localized()
    val opensSettings = localNetwork.action == LocalNetworkRecoveryAction.OpenSettings
    AuthHelperCard(
        icon = ListenUpIcons.WifiOff,
        text = explanation,
        modifier = modifier,
        action = {
            if (opensSettings) {
                // Settings opens on the app's page, not the permission — say where to go from there.
                Text(
                    text = stringResource(Res.string.connect_local_network_hint_android),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ListenUpButton(
                text =
                    stringResource(
                        if (opensSettings) Res.string.connect_local_network_open_settings else Res.string.connect_local_network_allow,
                    ),
                onClick = localNetwork.recover,
                filled = false,
                fillMaxWidth = false,
            )
        },
    )
}
