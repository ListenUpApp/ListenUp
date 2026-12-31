package com.calypsan.listenup.client.presentation.connect

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.domain.model.ServerWithStatus

/**
 * UI state for the server selection screen.
 *
 * Sealed hierarchy — the screen is always in exactly one of these states.
 * The list of servers is part of every state because it remains visible
 * throughout: while scanning, while connecting, and when an error surfaces.
 */
sealed interface ServerSelectUiState {
    /** The servers currently known to the screen. Always present. */
    val servers: List<ServerWithStatus>

    /** Looking for servers, and none has been found yet. */
    data class Discovering(
        override val servers: List<ServerWithStatus>,
    ) : ServerSelectUiState

    /**
     * The search has ended, and any server that turns up later still joins the list.
     *
     * [foundNothing] is true only when the search ran and no server answered. It stays false when the
     * local network was off limits: nobody looked, so nobody can say.
     */
    data class Ready(
        override val servers: List<ServerWithStatus>,
        val foundNothing: Boolean,
    ) : ServerSelectUiState

    /** Activating the selected server. */
    data class Connecting(
        override val servers: List<ServerWithStatus>,
        val selectedServerId: String,
    ) : ServerSelectUiState

    /**
     * Activating a server failed, or discovery itself was refused.
     *
     * [selectedServerId] names the server whose activation failed; it is null when the failure
     * belongs to discovery (the platform refused to browse). [error] is the typed cause — the
     * screen renders it, so the ViewModel carries no copy.
     */
    data class Error(
        override val servers: List<ServerWithStatus>,
        val selectedServerId: String?,
        val error: AppError,
    ) : ServerSelectUiState
}

/**
 * User actions on the server selection screen.
 */
sealed interface ServerSelectUiEvent {
    /** User selected a server from the discovered list. */
    data class ServerSelected(
        val server: ServerWithStatus,
    ) : ServerSelectUiEvent

    /** User wants to enter a server address manually. */
    data object ManualEntryClicked : ServerSelectUiEvent

    /** User wants to stay on the server this device has, where [ServerSelectViewModel.canTurnBack]. */
    data object BackClicked : ServerSelectUiEvent

    /** User wants to refresh discovery. */
    data object RefreshClicked : ServerSelectUiEvent

    /** Error was dismissed. */
    data object ErrorDismissed : ServerSelectUiEvent

    /**
     * The platform granted [android.permission.ACCESS_LOCAL_NETWORK] (or the
     * platform doesn't require it). Discovery can now start.
     */
    data object LocalNetworkPermissionGranted : ServerSelectUiEvent

    /**
     * The user denied [android.permission.ACCESS_LOCAL_NETWORK].
     * The VM will emit [ServerConnectError.LocalNetworkPermissionDenied] and
     * navigate to manual entry.
     */
    data object LocalNetworkPermissionDenied : ServerSelectUiEvent
}
