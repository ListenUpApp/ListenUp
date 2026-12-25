package com.calypsan.listenup.client.presentation.auth

import com.calypsan.listenup.api.error.AppError

/** What a device shows while it waits for somebody to sign it in from another one. */
sealed interface DeviceCodeUiState {
    /** A code is on its way. */
    data object GettingCode : DeviceCodeUiState

    /**
     * Somebody can approve [code] now.
     *
     * @property code as it is shown and typed: `K7QF-2M9X`.
     * @property isOffline whether the connection was lost. The device tries again by itself.
     */
    data class Showing(
        val code: String,
        val isOffline: Boolean = false,
    ) : DeviceCodeUiState

    /** Somebody said no. A new code comes only when it is asked for. */
    data object Declined : DeviceCodeUiState

    /** There is no code to show because of [error]. The device tries again by itself. */
    data class CantGetCode(
        val error: AppError,
    ) : DeviceCodeUiState

    /** Signed in as the person called [name]. */
    data class SignedIn(
        val name: String,
    ) : DeviceCodeUiState
}
