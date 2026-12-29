package com.calypsan.listenup.client.features.connect

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.model.Server
import com.calypsan.listenup.client.domain.model.ServerWithStatus
import com.calypsan.listenup.client.features.permission.LocalNetworkPermissionRecovery
import com.calypsan.listenup.client.features.permission.LocalNetworkRecoveryAction
import com.calypsan.listenup.client.features.tv.RemoteKeys
import com.calypsan.listenup.client.presentation.connect.ServerConnectUiState
import com.calypsan.listenup.client.presentation.connect.ServerSelectUiState
import com.calypsan.listenup.client.testing.assertNoMidWordBreaks
import com.calypsan.listenup.client.testing.assertNotClipped

internal val JuniperHouse = server("juniper", "Juniper House", "http://192.168.1.24:8080")
internal val AtticLibrary = server("attic", "Attic Library", "http://192.168.1.31:8080")

internal val Searching = ServerSelectUiState.Discovering([])
internal val NothingFound = ServerSelectUiState.Ready([], foundNothing = true)

/** The network permission was refused, so nobody looked. */
internal val NobodyLooked = ServerSelectUiState.Ready([], foundNothing = false)

internal fun found(vararg servers: ServerWithStatus) = ServerSelectUiState.Ready(servers.toList(), foundNothing = false)

private fun server(
    id: String,
    name: String,
    address: String,
) = ServerWithStatus(
    server =
        Server(
            id = id,
            name = name,
            apiVersion = "v1",
            serverVersion = "0.12.0",
            localUrl = address,
            remoteUrl = null,
            isActive = false,
            lastSeenAt = 0,
        ),
    isOnline = true,
)

/** Shows [content] as it is on a television, worked with a remote. */
@Composable
internal fun OnTelevision(content: @Composable () -> Unit) =
    CompositionLocalProvider(
        LocalDeviceContext provides DeviceContext(DeviceType.Tv),
        LocalInputModeManager provides RemoteKeys,
        content = content,
    )

/** The address page before anything is typed. */
@Composable
internal fun EmptyAddressPage() = AddressPage(ServerConnectUiState.Idle, address = "", onConnect = {})

/** The address page in [state], with [address] typed in and the local network open to it. */
@Composable
internal fun AddressPage(
    state: ServerConnectUiState,
    address: String,
    onConnect: () -> Unit,
) = ServerSetupContent(
        state = state,
        serverUrl = rememberTextFieldState(address),
        onConnect = onConnect,
        localNetwork =
            LocalNetworkPermissionRecovery(
                isGranted = true,
                action = LocalNetworkRecoveryAction.RequestPermission,
                recover = {},
            ),
        onBack = {},
    )

/** Asserts that no text on the screen is clipped, shortened or broken inside a word. */
internal fun ComposeTestRule.assertEveryTextIsWhole() {
    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
    repeat(texts.fetchSemanticsNodes().size) { texts[it].assertNotClipped().assertNoMidWordBreaks() }
}
