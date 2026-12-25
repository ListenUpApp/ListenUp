package com.calypsan.listenup.client.presentation.auth

/** Where somebody is in signing another device in from this one. */
sealed interface ApproveDeviceUiState {
    /** The code is typed here. What has been typed is the screen's, so that it stays when a code turns out wrong. */
    data class EnterCode(
        val isChecking: Boolean = false,
        val problem: DeviceCodeProblem? = null,
    ) : ApproveDeviceUiState

    /** Finding the device whose code was scanned. With a [problem] it has stopped, and can be tried again. */
    data class LookingUp(
        val problem: DeviceCodeProblem? = null,
    ) : ApproveDeviceUiState

    /**
     * Whether to sign [device] in.
     *
     * @property personId whose account it would be, for their avatar.
     * @property code as the other device shows it, to compare: `K7QF-2M9X`.
     */
    data class Asking(
        val device: DeviceToApprove,
        val personId: String,
        val personName: String,
        val code: String,
        val isAnswering: Boolean = false,
        val problem: DeviceCodeProblem? = null,
    ) : ApproveDeviceUiState

    /** Others use [device], so this person needs a PIN first. They have none, and nothing has been approved. */
    data class PinNeeded(
        val device: DeviceToApprove,
    ) : ApproveDeviceUiState

    /** [device] is signed in. */
    data class Approved(
        val device: DeviceToApprove,
    ) : ApproveDeviceUiState

    /** They said no, and nobody was signed in. */
    data object Declined : ApproveDeviceUiState
}

/**
 * A device waiting to be signed in, as it describes itself. Nothing checks what it says.
 *
 * @property name what it is called, or null when it doesn't say.
 * @property platform such as "Android TV", or null when it doesn't say.
 * @property deviceType for its icon.
 */
data class DeviceToApprove(
    val name: String?,
    val platform: String?,
    val deviceType: String?,
)

/** Why a code, or the answer to it, didn't get through. */
enum class DeviceCodeProblem {
    /** It is wrong, it ran out, or it was already answered. The server doesn't say which. */
    NOT_VALID,

    TOO_MANY_TRIES,

    NO_SERVER,

    OTHER,
}
