package com.calypsan.listenup.client.design.components

import com.calypsan.listenup.client.presentation.auth.SignOut
import com.calypsan.listenup.client.presentation.auth.SignOutStep
import com.calypsan.listenup.client.design.signingOutOr
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import listenup.composeapp.generated.resources.profiles_checking
import listenup.composeapp.generated.resources.common_sign_out_unsent_title
import listenup.composeapp.generated.resources.common_sign_out_unsent_text
import listenup.composeapp.generated.resources.common_sign_out_unsent_confirm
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
 * may be what they meant.
 *
 * It stays, busy, while what is waiting is sent. If that isn't enough, [UnsentChangesDialog] takes over.
 *
 * @param alone Signs them out of a device of their own. See [signingOutOr].
 */
@Composable
fun SignOutConfirmDialog(
    alone: SignOut,
    onDismiss: () -> Unit,
) {
    val profiles = LocalDeviceProfiles.current
    val signingOut = profiles.signingOutOr(alone)
    val step by signingOut.step.collectAsStateWithLifecycle()
    var isConfirmed by remember { mutableStateOf(false) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(isConfirmed) {
        if (isConfirmed) {
            val _ = signingOut.step.first { it != SignOutStep.Working }
            currentOnDismiss()
        }
    }
    val isBusy = step == SignOutStep.Working
    val dismiss = { if (!isBusy) onDismiss() }
    val signOut = {
        signingOut.start()
        isConfirmed = true
    }
    if (profiles != null && profiles.isShared) {
        SharedSignOutDialog(profiles = profiles, isBusy = isBusy, onConfirm = signOut, onDismiss = dismiss)
        return
    }
    ListenUpAlertDialog(
        onDismissRequest = dismiss,
        title = stringResource(Res.string.common_sign_out),
        confirmText = stringResource(Res.string.common_sign_out),
        onConfirm = signOut,
        confirmColor = MaterialTheme.colorScheme.error,
        confirmBusy = isBusy,
        confirmBusyText = stringResource(Res.string.profiles_checking),
        dismissText = stringResource(Res.string.common_cancel),
        onDismiss = dismiss,
        dismissEnabled = !isBusy,
    ) { Text(stringResource(Res.string.settings_are_you_sure_you_want)) }
}

@Composable
private fun SharedSignOutDialog(
    profiles: DeviceProfiles,
    isBusy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = LocalHaptics.current
    ListenUpAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.profiles_sign_out_title, profiles.firstName),
        confirmText = stringResource(Res.string.common_sign_out),
        onConfirm = onConfirm,
        confirmColor = MaterialTheme.colorScheme.error,
        confirmBusy = isBusy,
        confirmBusyText = stringResource(Res.string.profiles_checking),
        dismissText = stringResource(Res.string.common_cancel),
        onDismiss = onDismiss,
        dismissEnabled = !isBusy,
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
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(Res.string.profiles_sign_out_switch)) }
        }
    }
}

/** Asks whether to lose the changes the server hasn't got, once [signingOut] couldn't send them. */
@Composable
fun UnsentChangesDialog(signingOut: SignOut) {
    val step by signingOut.step.collectAsStateWithLifecycle()
    if (!step.isQuestion) return
    ListenUpAlertDialog(
        onDismissRequest = signingOut::cancel,
        title = stringResource(Res.string.common_sign_out_unsent_title),
        confirmText = stringResource(Res.string.common_sign_out_unsent_confirm),
        onConfirm = signingOut::goAhead,
        confirmColor = MaterialTheme.colorScheme.error,
        confirmBusy = step.isBusy,
        confirmBusyText = stringResource(Res.string.profiles_checking),
        dismissText = stringResource(Res.string.common_cancel),
        onDismiss = signingOut::cancel,
        dismissEnabled = !step.isBusy,
        focusDismissFirst = true,
    ) { Text(stringResource(Res.string.common_sign_out_unsent_text)) }
}
