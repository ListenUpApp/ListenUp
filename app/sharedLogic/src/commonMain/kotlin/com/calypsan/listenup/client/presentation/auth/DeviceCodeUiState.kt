package com.calypsan.listenup.client.presentation.auth

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.presentation.profiles.firstNameOf

/** What a device shows while it waits for somebody to sign it in from another one. */
sealed interface DeviceCodeUiState {
    /** A code is on its way. */
    data object GettingCode : DeviceCodeUiState

    /**
     * Somebody can approve [code] now.
     *
     * @property code as it is shown and typed: `K7QF-2M9X`.
     * @property link what the QR code holds.
     * @property isOffline whether the connection has been lost for a few seconds, and nobody can approve the code. The
     *   device tries again by itself.
     */
    data class Showing(
        val code: String,
        val link: String,
        val isOffline: Boolean = false,
    ) : DeviceCodeUiState

    /** Somebody said no. A new code comes only when it is asked for. */
    data object Declined : DeviceCodeUiState

    /** There is no code to show because of [error]. The device tries again by itself. */
    data class CantGetCode(
        val error: AppError,
    ) : DeviceCodeUiState

    /** The server is too old to sign a device in from another one: the password is the only way. */
    data object NotSupported : DeviceCodeUiState

    /** Signed in as the person called [name], whose [userId] colours their face. */
    data class SignedIn(
        val userId: String,
        val name: String,
    ) : DeviceCodeUiState {
        val firstName: String get() = firstNameOf(name)
    }
}
