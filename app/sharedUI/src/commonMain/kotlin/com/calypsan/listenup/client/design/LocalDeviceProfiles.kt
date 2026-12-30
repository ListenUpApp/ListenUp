package com.calypsan.listenup.client.design

import com.calypsan.listenup.client.presentation.profiles.LeaveToAdd
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What a library can do about the people this device is shared with. It reaches past the library, to
 * [com.calypsan.listenup.client.presentation.profiles.DeviceScreens].
 *
 * @property isShared Whether anyone else is here.
 * @property firstName Whose library is open.
 * @property leaveToAdd Closes the library for someone new to sign in.
 * @property device What to call this device in a sentence: "phone" or "tablet".
 */
@Immutable
data class DeviceProfiles(
    val isShared: Boolean,
    val firstName: String,
    val device: String,
    val switchProfile: () -> Unit,
    val signOut: () -> Unit,
    val leaveToAdd: suspend () -> LeaveToAdd,
)

/**
 * What signs out whoever is listening here: [alone] on a device of their own. On a shared one it takes their profile
 * off the list too and leads to the others, who would otherwise be left at a sign-in that isn't theirs.
 */
fun DeviceProfiles?.signOutOr(alone: () -> Unit): () -> Unit = this?.takeIf { it.isShared }?.signOut ?: alone

/** Null where a library shows without a device around it: a preview or a test. */
val LocalDeviceProfiles = staticCompositionLocalOf<DeviceProfiles?> { null }
