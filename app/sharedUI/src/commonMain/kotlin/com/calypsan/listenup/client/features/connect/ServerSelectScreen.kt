package com.calypsan.listenup.client.features.connect

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicatorSmall
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.ServerWithStatus
import com.calypsan.listenup.client.features.permission.RequestLocalNetworkPermission
import com.calypsan.listenup.client.features.permission.rememberLocalNetworkPermissionRecovery
import com.calypsan.listenup.client.presentation.error.localizedString
import com.calypsan.listenup.client.presentation.connect.ServerSelectUiEvent
import com.calypsan.listenup.client.presentation.connect.ServerSelectUiState
import com.calypsan.listenup.client.presentation.connect.ServerSelectViewModel
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_offline
import listenup.composeapp.generated.resources.common_online
import listenup.composeapp.generated.resources.common_refresh
import listenup.composeapp.generated.resources.common_selected
import listenup.composeapp.generated.resources.connect_add_server_manually
import listenup.composeapp.generated.resources.connect_enter_server_url_directly
import listenup.composeapp.generated.resources.connect_on_your_network
import listenup.composeapp.generated.resources.connect_rescan
import listenup.composeapp.generated.resources.connect_select_server
import listenup.composeapp.generated.resources.connect_select_server_subtitle
import listenup.composeapp.generated.resources.connect_version_prefix
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import com.calypsan.listenup.client.design.theme.HeroInk
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.runtime.key
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.features.devicesignin.TouchTargetsOnlyForTouch
import com.calypsan.listenup.client.features.devicesignin.remoteFocusRing
import listenup.composeapp.generated.resources.connect_no_servers_found
import listenup.composeapp.generated.resources.connect_no_servers_joining
import listenup.composeapp.generated.resources.connect_no_servers_joining_tv
import listenup.composeapp.generated.resources.connect_no_servers_needs
import listenup.composeapp.generated.resources.connect_no_servers_running
import listenup.composeapp.generated.resources.connect_searching

/**
 * Server selection — the first screen of the connect flow. Lists servers discovered via mDNS
 * (plus previously connected ones), with a manual-entry escape hatch and a rescan control.
 * Renders through the shared [ConnectScaffold].
 *
 * @param onServerActivated Invoked when a selected server is activated.
 * @param onManualEntryRequested Invoked when the user opts to enter an address manually.
 * @param onBack Leads to whatever opened this screen; null when nothing did. Whoever came from a server they are
 *   still on goes back to that one instead.
 */
@Composable
fun ServerSelectScreen(
    onServerActivated: () -> Unit,
    onManualEntryRequested: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    viewModel: ServerSelectViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val rescan = rememberLocalNetworkAwareRescan(viewModel)

    LaunchedEffect(viewModel) {
        viewModel.navigationEvents.collect { event ->
            when (event) {
                ServerSelectViewModel.NavigationEvent.ServerActivated -> onServerActivated()
                ServerSelectViewModel.NavigationEvent.GoToManualEntry -> onManualEntryRequested()
            }
        }
    }

    // Surface activation errors via snackbar; dismissing clears the VM overlay.
    LaunchedEffect(state) {
        val current = state
        if (current is ServerSelectUiState.Error) {
            snackbarHostState.showSnackbar(current.error.localizedString())
            viewModel.onEvent(ServerSelectUiEvent.ErrorDismissed)
        }
    }

    val turnBack = { viewModel.onEvent(ServerSelectUiEvent.BackClicked) }
    val back: (() -> Unit)? = if (viewModel.canTurnBack) turnBack else onBack
    PlatformBackHandler(enabled = back != null) { back?.invoke() }

    Box(modifier = modifier.fillMaxSize()) {
        ServerSelectContent(
            state = state,
            onSelect = { viewModel.onEvent(ServerSelectUiEvent.ServerSelected(it)) },
            onAddManually = { viewModel.onEvent(ServerSelectUiEvent.ManualEntryClicked) },
            onRescan = rescan,
            // A remote has a Back of its own.
            onBack = back.takeUnless { LocalDeviceContext.current.isLeanback },
        )
        SnackbarHost(
            hostState = snackbarHostState,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(Spacing.lg),
        )
    }
}

/** Stateless body of [ServerSelectScreen]. */
@Composable
internal fun ServerSelectContent(
    state: ServerSelectUiState,
    onSelect: (ServerWithStatus) -> Unit,
    onAddManually: () -> Unit,
    onRescan: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val isDiscovering = state is ServerSelectUiState.Discovering
    val foundNothing = (state as? ServerSelectUiState.Ready)?.foundNothing == true
    val connectingId = (state as? ServerSelectUiState.Connecting)?.selectedServerId
    val selectedId = connectingId ?: (state as? ServerSelectUiState.Error)?.selectedServerId
    val isLeanback = LocalDeviceContext.current.isLeanback
    val focus = remember { PickerFocus() }
    if (isLeanback) focus.Follow(state.servers.map { it.server.id })

    // Looking again after finding nothing leaves a television's page as it is, so that Rescan stays under the focus.
    var hasFoundNothing by remember(state.servers.isEmpty()) { mutableStateOf(false) }
    if (foundNothing) SideEffect { hasFoundNothing = true }
    val isLookingAgain = isLeanback && isDiscovering && hasFoundNothing

    ConnectScaffold(
        title = stringResource(Res.string.connect_select_server),
        subtitle = stringResource(Res.string.connect_select_server_subtitle),
        foundNothing = foundNothing || isLookingAgain,
        modifier = modifier,
        onBack = onBack,
    ) {
        NetworkHeader(
            count = state.servers.size,
            isDiscovering = isDiscovering,
            onRescan = onRescan,
            rescanModifier = focus.watch(PickerFocus.Stop.Rescan),
        )

        state.servers.forEachIndexed { index, serverWithStatus ->
            key(serverWithStatus.server.id) {
                ServerRow(
                    serverWithStatus = serverWithStatus,
                    isSelected = selectedId == serverWithStatus.server.id,
                    isConnecting = connectingId == serverWithStatus.server.id,
                    onClick = { onSelect(serverWithStatus) },
                    modifier =
                        focus
                            .watch(PickerFocus.Stop.Server(serverWithStatus.server.id))
                            .then(if (index == 0) Modifier.focusRequester(focus.firstServer) else Modifier),
                )
            }
        }

        when {
            foundNothing || isLookingAgain -> NothingFound(isLeanback, isLookingAgain)
            state.servers.isEmpty() && isDiscovering -> Searching()
        }

        AddServerRow(
            onClick = onAddManually,
            modifier = focus.watch(PickerFocus.Stop.AddManually).focusRequester(focus.addManually),
        )

        // The card has the guide already, and a television says it beside the list.
        if (!foundNothing && !isLeanback) SetupGuideLine()
    }
}

/**
 * Where a remote's focus goes by itself: to the first server there is, or to adding one by hand until then, and there
 * again when the server it was on goes away. It never leaves Rescan, which whoever is waiting may want to press again.
 */
private class PickerFocus {
    val firstServer = FocusRequester()
    val addManually = FocusRequester()
    private var stop: Stop? = null
    private var hadServers: Boolean? = null

    /** What the focus can be on. */
    sealed interface Stop {
        data object Rescan : Stop

        data object AddManually : Stop

        /** The row of the server with this [id]. */
        data class Server(
            val id: String,
        ) : Stop
    }

    /** Remembers [stop] while it has the focus, and after it has gone from the page with it. */
    fun watch(stop: Stop): Modifier = Modifier.onFocusChanged { if (it.hasFocus) this.stop = stop }

    @Composable
    fun Follow(serverIds: List<String>) {
        LaunchedEffect(serverIds) {
            val hasServers = serverIds.isNotEmpty()
            val isServerGone = (stop as? Stop.Server)?.let { it.id !in serverIds } ?: false
            val isListTurned = hasServers != hadServers && stop != Stop.Rescan
            hadServers = hasServers
            if (isServerGone || isListTurned) (if (hasServers) firstServer else addManually).requestFocus()
        }
    }
}

/**
 * Asks for the local network permission on first composition and tells [viewModel] the answer,
 * then keeps watching it: a grant that arrives after a denial — from Rescan's re-request or from
 * Settings — starts discovery on return to this screen.
 *
 * Returns the Rescan action. Without the permission a rescan would find nothing, silently, so it
 * asks again instead (or opens Settings once the system has stopped asking).
 */
@Composable
private fun rememberLocalNetworkAwareRescan(viewModel: ServerSelectViewModel): () -> Unit {
    val localNetwork = rememberLocalNetworkPermissionRecovery()

    // Guard: forward the permission result exactly once per ViewModel lifetime.
    // rememberSaveable (not remember) survives configuration changes — the same
    // ViewModel instance continues after rotation, so without this guard a
    // recomposition would fire a second permission callback and double-start
    // discovery (or worse, trigger a spurious denial → navigate-to-manual-entry).
    var permissionResolved by rememberSaveable { mutableStateOf(false) }
    // Whether that first answer was a denial — the one case a later grant must still act on.
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    if (!permissionResolved) {
        RequestLocalNetworkPermission { granted ->
            permissionResolved = true
            if (granted) {
                viewModel.onEvent(ServerSelectUiEvent.LocalNetworkPermissionGranted)
            } else {
                permissionDenied = true
                viewModel.onEvent(ServerSelectUiEvent.LocalNetworkPermissionDenied)
            }
        }
    }

    // A grant that arrives after the denial — from Rescan's re-request or from Settings — starts
    // discovery (and re-runs any activation the denial blocked) on return to this screen.
    LaunchedEffect(localNetwork.isGranted) {
        if (permissionDenied && localNetwork.isGranted) {
            permissionDenied = false
            viewModel.onEvent(ServerSelectUiEvent.LocalNetworkPermissionGranted)
        }
    }

    return {
        if (permissionDenied && !localNetwork.isGranted) {
            localNetwork.recover()
        } else {
            viewModel.onEvent(ServerSelectUiEvent.RefreshClicked)
        }
    }
}

@Composable
private fun NetworkHeader(
    count: Int,
    isDiscovering: Boolean,
    onRescan: () -> Unit,
    rescanModifier: Modifier = Modifier,
) {
    // Large text leaves no room for both, and Rescan drops to a line of its own.
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.connect_on_your_network).uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            CountBadge(count)
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            RescanChip(isDiscovering = isDiscovering, onRescan = onRescan, modifier = rescanModifier)
        }
    }
}

/** Stays in place, and keeps a remote's focus, while a search is running; it only stops answering. */
@Composable
private fun RescanChip(
    isDiscovering: Boolean,
    onRescan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    TouchTargetsOnlyForTouch {
        AssistChip(
            onClick = { if (!isDiscovering) onRescan() },
            label = { Text(stringResource(Res.string.connect_rescan)) },
            leadingIcon = {
                if (isDiscovering) {
                    // As large as the icon it stands in for, so that the chip keeps its width.
                    ListenUpLoadingIndicator(size = 18.dp)
                } else {
                    Icon(
                        ListenUpIcons.Refresh,
                        contentDescription = stringResource(Res.string.common_refresh),
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
            colors =
                AssistChipDefaults
                    .assistChipColors(labelColor = if (isDiscovering) ink.copy(alpha = 0.38f) else ink),
            modifier =
                modifier
                    .remoteFocusRing(corner = 12.dp)
                    .semantics { if (isDiscovering) disabled() },
        )
    }
}

@Composable
private fun CountBadge(count: Int) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
        )
    }
}

/** Keeps a remote's focus while it is connected to, like [RescanChip]; it only stops answering. */
@Composable
private fun ServerRow(
    serverWithStatus: ServerWithStatus,
    isSelected: Boolean,
    isConnecting: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val server = serverWithStatus.server
    val onRow =
        if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val onRowMuted =
        if (isSelected) {
            HeroInk.muted()
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

    Surface(
        selected = isSelected,
        onClick = { if (!isConnecting) onClick() },
        shape = MaterialTheme.shapes.large,
        color =
            if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        // The servers are one choice of several: the row says so, not only its fill and check.
        modifier =
            modifier.fillMaxWidth().remoteFocusRing(corner = 28.dp).semantics {
                role = Role.RadioButton
                if (isConnecting) disabled()
            },
    ) {
        Row(
            modifier = Modifier.padding(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color =
                    if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        ListenUpIcons.Dns,
                        contentDescription = null,
                        tint =
                            if (isSelected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = onRow,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                server.getBestUrl()?.let { url ->
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodySmall,
                        color = onRowMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusRow(
                    isOnline = serverWithStatus.isOnline,
                    version = server.serverVersion,
                    onRowMuted = onRowMuted,
                )
            }

            ServerRowTrailing(isSelected = isSelected, isConnecting = isConnecting)
        }
    }
}

@Composable
private fun StatusRow(
    isOnline: Boolean,
    version: String,
    onRowMuted: Color,
) {
    Row(
        modifier = Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = if (isOnline) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(8.dp),
            content = {},
        )
        Text(
            text = stringResource(if (isOnline) Res.string.common_online else Res.string.common_offline),
            style = MaterialTheme.typography.bodySmall,
            color = onRowMuted,
        )
        version.takeIf { it != "unknown" }?.let { knownVersion ->
            Text(
                text = stringResource(Res.string.connect_version_prefix, knownVersion),
                style = MaterialTheme.typography.bodySmall,
                color = onRowMuted.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
private fun ServerRowTrailing(
    isSelected: Boolean,
    isConnecting: Boolean,
) {
    // An idle row shows no trailing mark: the whole row is the button, with no disclosure chevron.
    when {
        isConnecting -> {
            ListenUpLoadingIndicatorSmall()
        }

        isSelected -> {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = ListenUpIcons.Check,
                        contentDescription = stringResource(Res.string.common_selected),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AddServerRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().remoteFocusRing(corner = 28.dp).semantics { role = Role.Button },
    ) {
        Row(
            modifier = Modifier.padding(Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        ListenUpIcons.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.connect_add_server_manually),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(Res.string.connect_enter_server_url_directly),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Searching() {
    Text(
        text = stringResource(Res.string.connect_searching),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * What to do when the search ends empty, for someone new, someone joining a friend, and someone whose server didn't
 * answer. On a television the guide is beside this instead, and an invite link is opened on the phone. It stays there
 * while the search [isLookingAgain].
 */
@Composable
private fun NothingFound(
    isLeanback: Boolean,
    isLookingAgain: Boolean,
) {
    if (isLeanback) {
        val title = if (isLookingAgain) Res.string.connect_searching else Res.string.connect_no_servers_found
        NothingFoundIntro(stringResource(title)) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            NothingFoundHint(stringResource(Res.string.connect_no_servers_joining_tv), muted)
            NothingFoundHint(stringResource(Res.string.connect_no_servers_running), muted)
        }
        return
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            modifier = Modifier.padding(start = Spacing.lg, top = 20.dp, end = Spacing.lg, bottom = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NothingFoundIntro(stringResource(Res.string.connect_no_servers_found))
            SetupGuideButton()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val ink = MaterialTheme.colorScheme.onSurface
                NothingFoundHint(stringResource(Res.string.connect_no_servers_joining), ink)
                NothingFoundHint(stringResource(Res.string.connect_no_servers_running), ink)
            }
        }
    }
}

@Composable
private fun NothingFoundIntro(
    title: String,
    hints: @Composable ColumnScope.() -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier =
                Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
        )
        Text(
            text = stringResource(Res.string.connect_no_servers_needs),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        hints()
    }
}

@Composable
private fun NothingFoundHint(
    text: String,
    color: Color,
) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = color)
}
