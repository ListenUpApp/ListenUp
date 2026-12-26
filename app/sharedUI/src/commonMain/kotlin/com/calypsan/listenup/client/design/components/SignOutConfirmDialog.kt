package com.calypsan.listenup.client.design.components

import com.calypsan.listenup.client.design.LocalDeviceContext
import listenup.composeapp.generated.resources.profiles_sign_out_text_streaming
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.DeviceProfiles
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import listenup.composeapp.generated.resources.profiles_sign_out_switch
import listenup.composeapp.generated.resources.profiles_sign_out_text
import listenup.composeapp.generated.resources.profiles_sign_out_title
import androidx.compose.runtime.Composable
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_sign_out
import listenup.composeapp.generated.resources.settings_are_you_sure_you_want
import org.jetbrains.compose.resources.stringResource

/**
 * Asks before signing out. On a shared device it says whose library goes, that the others stay, and that switching
 * may be what they meant; [onConfirm] is then left to [LocalDeviceProfiles], which takes their profile off the list too.
 */
@Composable
fun SignOutConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val profiles = LocalDeviceProfiles.current
    if (profiles != null && profiles.isShared) {
        SharedSignOutDialog(profiles, onDismiss)
        return
    }
    ListenUpDestructiveDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.common_sign_out),
        text = stringResource(Res.string.settings_are_you_sure_you_want),
        confirmText = stringResource(Res.string.common_sign_out),
        onConfirm = onConfirm,
        dismissText = stringResource(Res.string.common_cancel),
    )
}

@Composable
private fun SharedSignOutDialog(
    profiles: DeviceProfiles,
    onDismiss: () -> Unit,
) {
    val haptics = LocalHaptics.current
    ListenUpAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.profiles_sign_out_title, profiles.firstName),
        confirmText = stringResource(Res.string.common_sign_out),
        onConfirm = {
            onDismiss()
            profiles.signOut()
        },
        confirmColor = MaterialTheme.colorScheme.error,
        dismissText = stringResource(Res.string.common_cancel),
        onDismiss = onDismiss,
        focusDismissFirst = true,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(
                stringResource(
                    if (LocalDeviceContext.current.supportsDownloads) {
                        Res.string.profiles_sign_out_text
                    } else {
                        Res.string.profiles_sign_out_text_streaming
                    },
                    profiles.device,
                ),
            )
            FilledTonalButton(
                onClick = {
                    haptics.press()
                    onDismiss()
                    profiles.switchProfile()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.profiles_sign_out_switch)) }
        }
    }
}
