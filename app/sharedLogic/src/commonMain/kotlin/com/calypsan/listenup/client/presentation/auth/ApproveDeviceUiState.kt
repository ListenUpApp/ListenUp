package com.calypsan.listenup.client.presentation.auth

import com.calypsan.listenup.client.device.DeviceGlyph
import com.calypsan.listenup.client.device.deviceGlyphFor
import com.calypsan.listenup.client.presentation.profiles.firstNameOf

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
     * @property serverName the server both are on, or null when it couldn't be asked.
     * @property code as the other device shows it, to compare: `K7QF-2M9X`.
     */
    data class Asking(
        val device: DeviceToApprove,
        val personId: String,
        val personName: String,
        val serverName: String?,
        val code: String,
        val isAnswering: Boolean = false,
        val problem: DeviceCodeProblem? = null,
    ) : ApproveDeviceUiState {
        val firstName: String get() = firstNameOf(personName)
    }

    /**
     * Others use [device], so this person needs a PIN first. They have none, and nothing has been approved. Once they
     * have made one the question is back by itself.
     */
    data class PinNeeded(
        val device: DeviceToApprove,
        val personId: String,
        val personName: String,
    ) : ApproveDeviceUiState

    /**
     * The scanned code is another server's, so nothing was sent.
     *
     * @property theirs the server the code is for, or null when the code doesn't say.
     * @property ours the server this device is on, or null when it couldn't be asked.
     */
    data class OtherServer(
        val theirs: String?,
        val ours: String?,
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
 * @property name what it is called, on one line and no longer than 60 letters, or null when it doesn't say.
 * @property platform such as "Android", or null when it doesn't say.
 * @property deviceType as it sends it: "tv" or "phone".
 */
data class DeviceToApprove(
    val name: String?,
    val platform: String?,
    val deviceType: String?,
) {
    /** What it is, for its picture. */
    val glyph: DeviceGlyph get() = deviceGlyphFor(deviceType)

    /** What kind of device it is, "Android TV" or "iPadOS", or null when it doesn't say. */
    val kind: String?
        get() = if (glyph == DeviceGlyph.Tv && platform == ANDROID) ANDROID_TV else platform

    /** What a sentence can call it while it has no name, "this Android TV", or null when only "this device" will do. */
    val unnamedAs: String?
        get() = kind.takeIf { glyph == DeviceGlyph.Tv }
}

private const val ANDROID = "Android"
private const val ANDROID_TV = "Android TV"

/** Why a code, or the answer to it, didn't get through. */
enum class DeviceCodeProblem {
    /** A typed code is wrong, ran out, or was already answered. The server doesn't say which. */
    NOT_VALID,

    /** The same of a scanned code, or of one that was right a moment ago, so it can't be a slip of the finger. */
    EXPIRED,

    TOO_MANY_TRIES,

    NO_SERVER,

    OTHER,
}
