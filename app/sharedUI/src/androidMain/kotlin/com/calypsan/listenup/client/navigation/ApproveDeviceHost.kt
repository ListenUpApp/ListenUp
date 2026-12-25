package com.calypsan.listenup.client.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.data.repository.DeepLinkManager
import com.calypsan.listenup.client.design.DeviceApprovals
import com.calypsan.listenup.client.design.LocalDeviceApprovals
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.features.devicesignin.ApproveDeviceActions
import com.calypsan.listenup.client.features.devicesignin.ApproveDeviceSheet
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceUiState
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceViewModel
import com.calypsan.listenup.client.share.ShareTarget
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.device_sign_in_approved
import listenup.composeapp.generated.resources.device_sign_in_approved_unknown
import listenup.composeapp.generated.resources.device_sign_in_declined
import org.jetbrains.compose.resources.getString
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Signing another device in, over whichever of the library's [screens] is showing: for a code that was scanned, which
 * arrives as a link, or one typed from the list of devices.
 *
 * While someone makes the PIN they need first, the question stands aside for those screens and comes back after them.
 */
@Composable
internal fun ApproveDeviceHost(
    backStack: NavBackStack<NavKey>,
    thisDevice: String,
    deepLinkManager: DeepLinkManager = koinInject(),
    viewModel: ApproveDeviceViewModel = koinViewModel(),
    screens: @Composable () -> Unit,
) {
    val snackbars = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val link by deepLinkManager.pendingTarget.collectAsStateWithLifecycle()
    var isOpen by rememberSaveable { mutableStateOf(false) }
    var approved by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(link) {
        val scanned = link as? ShareTarget.DeviceSignIn ?: return@LaunchedEffect
        viewModel.open(scanned.userCode, scanned.serverInstanceId, scanned.serverName)
        isOpen = true
        deepLinkManager.consumeTarget()
    }

    // Also for an answer that arrives after the sheet was closed: it was given, so what came of it is said.
    val isAnswered = state is ApproveDeviceUiState.Approved || state is ApproveDeviceUiState.Declined
    LaunchedEffect(state) {
        val end = state
        if (!isAnswered) return@LaunchedEffect
        isOpen = false
        if (end is ApproveDeviceUiState.Approved) approved++
        viewModel.typeAnother()
        scope.launch { snackbars.showSnackbar(end.outcome()) }
    }

    val approvals =
        remember(approved, viewModel) {
            DeviceApprovals(
                count = approved,
                typeCode = {
                    viewModel.typeAnother()
                    isOpen = true
                },
            )
        }
    CompositionLocalProvider(LocalDeviceApprovals provides approvals, content = screens)

    if (isOpen && !isAnswered && backStack.lastOrNull() !is PinSetup) {
        ApproveDeviceSheet(
            state = state,
            thisDevice = thisDevice,
            actions =
                remember(viewModel, backStack) {
                    ApproveDeviceActions(
                        enterCode = viewModel::enterCode,
                        retry = viewModel::retry,
                        approve = viewModel::approve,
                        decline = viewModel::decline,
                        makePin = { backStack.add(PinSetup(toAddSomeone = false)) },
                        close = { isOpen = false },
                    )
                },
        )
    }
}

private suspend fun ApproveDeviceUiState.outcome(): String {
    if (this !is ApproveDeviceUiState.Approved) return getString(Res.string.device_sign_in_declined)
    val name = device.name ?: return getString(Res.string.device_sign_in_approved_unknown)
    return getString(Res.string.device_sign_in_approved, name)
}
