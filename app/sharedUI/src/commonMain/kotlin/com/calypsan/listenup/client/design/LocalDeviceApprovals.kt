package com.calypsan.listenup.client.design

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf

/**
 * Signing other devices in from this one, over whichever screen is showing.
 *
 * @property count How many have been signed in since the app opened, for a list of devices to know when to look again.
 * @property typeCode Opens the question for a code that is typed.
 */
@Immutable
data class DeviceApprovals(
    val count: Int,
    val typeCode: () -> Unit,
)

/** Null where a screen shows without the app around it: a preview or a test. */
val LocalDeviceApprovals = compositionLocalOf<DeviceApprovals?> { null }
