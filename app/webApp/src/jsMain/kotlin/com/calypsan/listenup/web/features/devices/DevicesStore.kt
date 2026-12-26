package com.calypsan.listenup.web.features.devices

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceUiState
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceViewModel
import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.client.presentation.settings.DevicesViewModel
import com.calypsan.listenup.web.features.profile.PinSetupSession
import com.calypsan.listenup.web.features.profile.graphPinSetup
import com.calypsan.listenup.web.nav.RouteSession
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin

/**
 * An open Devices session: where you are signed in, and the two ways to stop being somewhere else.
 * Neither signs out the device it is used on — that is the account menu's Sign out.
 */
class DevicesSession(
    val state: StateFlow<DevicesUiState>,
    val onRevoke: (String) -> Unit,
    val onSignOutOthers: () -> Unit,
    val onRetry: () -> Unit,
    val signIn: DeviceSignInSession,
    override val close: () -> Unit,
) : RouteSession

/** Signing another device in from here by typing its code, and the PIN that may be needed first. */
class DeviceSignInSession(
    val state: StateFlow<ApproveDeviceUiState>,
    val onCode: (String) -> Unit,
    val onApprove: () -> Unit,
    val onDecline: () -> Unit,
    /** Back to an empty code, from wherever the last one ended. */
    val onStartOver: () -> Unit,
    /** A device was signed in: it joins the list a moment later. */
    val onSignedIn: () -> Unit,
    val pin: PinSetupSession,
)

/** How the page gets its session. */
typealias OpenDevices = () -> DevicesSession

/** The production source: the shared [DevicesViewModel] over the started graph. */
fun graphDevices(koin: Koin): OpenDevices =
    {
        val viewModel = koin.get<DevicesViewModel>()
        val approval = koin.get<ApproveDeviceViewModel>()
        val store =
            ViewModelStore().apply {
                put(DEVICES_STORE_KEY, viewModel)
                put("approve-device", approval)
            }
        DevicesSession(
            state = viewModel.uiState,
            onRevoke = viewModel::revokeDevice,
            onSignOutOthers = viewModel::signOutOtherDevices,
            onRetry = viewModel::retry,
            signIn =
                DeviceSignInSession(
                    state = approval.state,
                    onCode = approval::enterCode,
                    onApprove = approval::approve,
                    onDecline = approval::decline,
                    onStartOver = approval::typeAnother,
                    onSignedIn = viewModel::deviceApproved,
                    pin = graphPinSetup(koin, store),
                ),
            close = store::clear,
        )
    }

private const val DEVICES_STORE_KEY = "devices"
