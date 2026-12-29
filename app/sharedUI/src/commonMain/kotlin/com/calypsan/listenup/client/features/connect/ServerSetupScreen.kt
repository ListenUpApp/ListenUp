package com.calypsan.listenup.client.features.connect

import androidx.compose.runtime.getValue
import com.calypsan.listenup.client.design.components.ForwardEdits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.auth.components.AuthHelperCard
import com.calypsan.listenup.api.error.ServerConnectError
import com.calypsan.listenup.client.features.permission.LocalNetworkAccessCard
import com.calypsan.listenup.client.features.permission.LocalNetworkPermissionRecovery
import com.calypsan.listenup.client.features.permission.rememberLocalNetworkPermissionRecovery
import com.calypsan.listenup.client.presentation.error.localized
import com.calypsan.listenup.client.presentation.connect.ServerConnectUiState
import com.calypsan.listenup.client.presentation.connect.ServerConnectViewModel
import com.calypsan.listenup.client.presentation.connect.isClearlyRemoteServerAddress
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.connect_connect
import listenup.composeapp.generated.resources.connect_connect_to_server
import listenup.composeapp.generated.resources.connect_connect_to_server_subtitle
import listenup.composeapp.generated.resources.connect_server_url
import listenup.composeapp.generated.resources.connect_server_url_hint
import listenup.composeapp.generated.resources.connect_server_url_placeholder
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.features.devicesignin.remoteFocusRing

/**
 * Manual server-URL entry — reached from server selection when discovery doesn't surface the
 * target. Renders through the shared [ConnectScaffold]; the hero back affordance pops to selection.
 *
 * @param onServerVerified Invoked once the entered URL is verified and saved.
 * @param onBack Pops back to server selection; null hides the back affordance.
 */
@Composable
fun ServerSetupScreen(
    onServerVerified: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    viewModel: ServerConnectViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val serverUrl = rememberTextFieldState()
    // Typing a new address retires the last failure; seeding the field does not.
    serverUrl.ForwardEdits { viewModel.clearError() }
    val localNetwork = rememberLocalNetworkPermissionRecovery()

    LaunchedEffect(state) {
        if (state is ServerConnectUiState.Verified) {
            onServerVerified()
        }
    }

    // Returning from the permission dialog or from Settings with access granted re-runs the
    // attempt the denial blocked — the user should not have to press Connect a second time.
    LaunchedEffect(localNetwork.isGranted) {
        if (localNetwork.isGranted) viewModel.retryAfterLocalNetworkGrant()
    }

    ServerSetupContent(
        state = state,
        serverUrl = serverUrl,
        onConnect = { viewModel.submitUrl(serverUrl.text.toString()) },
        localNetwork = localNetwork,
        onBack = onBack,
        modifier = modifier,
    )
}

/**
 * Stateless body of [ServerSetupScreen].
 *
 * @param localNetwork The local network permission and the action that restores it.
 */
@Composable
internal fun ServerSetupContent(
    state: ServerConnectUiState,
    serverUrl: TextFieldState,
    onConnect: () -> Unit,
    localNetwork: LocalNetworkPermissionRecovery,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val isLeanback = LocalDeviceContext.current.isLeanback
    val field = remember { FocusRequester() }
    if (isLeanback) LaunchedEffect(Unit) { field.requestFocus() }

    Box(modifier = modifier.fillMaxSize()) {
        ConnectScaffold(
            title = stringResource(Res.string.connect_connect_to_server),
            subtitle = stringResource(Res.string.connect_connect_to_server_subtitle),
            onBack = onBack,
        ) {
            val isVerifying = state is ServerConnectUiState.Verifying
            val errorState = state as? ServerConnectUiState.Error
            val blockedByPermission = errorState?.error is ServerConnectError.LocalNetworkPermissionDenied

            ListenUpTextField(
                state = serverUrl,
                modifier = Modifier.focusRequester(field).remoteFocusRing(corner = 20.dp),
                label = stringResource(Res.string.connect_server_url),
                placeholder = stringResource(Res.string.connect_server_url_placeholder),
                isError = errorState != null,
                // The permission card below says it with the fix attached; don't say it twice.
                supportingText = errorState?.error?.takeUnless { blockedByPermission }?.localized(),
                leadingIcon = ListenUpIcons.Link,
                keyboardOptions =
                    KeyboardOptions(
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                        // A television's keyboard hides the page, so it waits for OK on the field.
                        showKeyboardOnFocus = !isLeanback,
                    ),
                onKeyboardAction = { onConnect() },
            )

            // Shown up front whenever the permission is missing, not only after a failed connect:
            // on Android 17 every LAN address will fail without it. It steps aside while the typed
            // address is clearly remote, which the permission can't be what blocks.
            val upFront = !localNetwork.isGranted && !isClearlyRemoteServerAddress(serverUrl.text.toString())
            if (upFront || blockedByPermission) {
                LocalNetworkAccessCard(localNetwork)
            }

            AuthHelperCard(
                icon = ListenUpIcons.Lightbulb,
                text = stringResource(Res.string.connect_server_url_hint),
            )

            ListenUpButton(
                text = stringResource(Res.string.connect_connect),
                onClick = onConnect,
                modifier = Modifier.remoteFocusRing(corner = 28.dp),
                leadingIcon = ListenUpIcons.CloudDone,
                isLoading = isVerifying,
                enabled = serverUrl.text.isNotBlank() && !isVerifying,
            )

            // Someone who refused the network permission comes straight here, past the picker that has it too.
            if (!isLeanback) SetupGuideLine()
        }
    }
}
