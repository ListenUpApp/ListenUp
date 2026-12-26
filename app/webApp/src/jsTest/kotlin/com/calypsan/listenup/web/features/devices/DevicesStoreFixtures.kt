package com.calypsan.listenup.web.features.devices

import com.calypsan.listenup.client.presentation.auth.ApproveDeviceUiState
import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.web.features.profile.PinSetupSession
import com.calypsan.listenup.web.features.profile.fixedPinSetup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A session over a state that never changes — the shape specs pass in place of the graph. */
fun fixedDevices(
    state: DevicesUiState = DevicesUiState.Loading,
    onRevoke: (String) -> Unit = {},
    onSignOutOthers: () -> Unit = {},
    onRetry: () -> Unit = {},
    signIn: DeviceSignInSession = fixedDeviceSignIn(),
): OpenDevices =
    {
        DevicesSession(
            state = MutableStateFlow(state),
            onRevoke = onRevoke,
            onSignOutOthers = onSignOutOthers,
            onRetry = onRetry,
            signIn = signIn,
            close = {},
        )
    }

/** Signing a device in, over [state]. */
fun fixedDeviceSignIn(
    state: StateFlow<ApproveDeviceUiState> = MutableStateFlow(ApproveDeviceUiState.EnterCode()),
    onCode: (String) -> Unit = {},
    onApprove: () -> Unit = {},
    onDecline: () -> Unit = {},
    onStartOver: () -> Unit = {},
    onSignedIn: () -> Unit = {},
    pin: PinSetupSession = fixedPinSetup(),
) = DeviceSignInSession(state, onCode, onApprove, onDecline, onStartOver, onSignedIn, pin)
