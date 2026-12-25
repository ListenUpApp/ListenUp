package com.calypsan.listenup.api.dto.auth

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A device's open request to be signed in by somebody who already is, somewhere else.
 *
 * @property userCode names the request. It is shown on the screen for anyone to read, and signs nobody in by itself.
 *   Eight characters, with no separator.
 * @property deviceSecret collects the session once somebody approves. It never leaves the device that asked.
 * @property expiresAt when the request ends if nobody answers it, in epoch milliseconds.
 */
@Serializable
@SerialName("DeviceSignInTicket")
data class DeviceSignInTicket(
    @SerialName("userCode")
    val userCode: String,
    @SerialName("deviceSecret")
    val deviceSecret: String,
    @SerialName("expiresAt")
    val expiresAt: Long,
) {
    /** Leaves the secret out, so that logging a ticket can't give it away. */
    override fun toString(): String = "DeviceSignInTicket(userCode=$userCode, expiresAt=$expiresAt)"
}

/** Where a device's request to be signed in has got to. Everything but [WAITING] is final. */
@Serializable
enum class DeviceSignInStatus {
    @SerialName("WAITING")
    WAITING,

    /** Somebody approved it. The session waits to be collected, for a short while. */
    @SerialName("APPROVED")
    APPROVED,

    @SerialName("DECLINED")
    DECLINED,

    /** It ran out, was already collected, or never existed. A new request is the way on from all three. */
    @SerialName("EXPIRED")
    EXPIRED,

    /** What an older app reads a state a newer server added as. The server never sends it. */
    @SerialName("UNKNOWN")
    UNKNOWN,
}

/** What `AuthServicePublic.observeDeviceSignIn` sends. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@SerialName("DeviceSignInEvent")
data class DeviceSignInEvent(
    /** A state this build has never heard of reads as [DeviceSignInStatus.UNKNOWN]. Always encoded. */
    @SerialName("status")
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val status: DeviceSignInStatus = DeviceSignInStatus.UNKNOWN,
)

/**
 * What somebody sees of a device before deciding whether to sign it in.
 *
 * @property device what the device says about itself. Nothing checks it.
 * @property hasOthers whether the device says that somebody already has a profile on it.
 * @property expiresAt when the request ends if nobody answers it, in epoch milliseconds.
 */
@Serializable
@SerialName("DeviceSignInDetails")
data class DeviceSignInDetails(
    @SerialName("device")
    val device: DeviceInfo,
    @SerialName("hasOthers")
    val hasOthers: Boolean,
    @SerialName("expiresAt")
    val expiresAt: Long,
)
