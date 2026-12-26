@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.dto.auth.DeviceSignInDetails
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.result.AppResult

/**
 * Signing one device in from another: this device shows a code, and somebody who is signed in elsewhere approves it.
 * The first three are for the device that wants to be signed in, the last two for the one that answers.
 */
internal interface DeviceSignInRepository {
    /** Asks for a code to show. [hasOthers] says whether somebody already has a profile on this device. */
    suspend fun request(hasOthers: Boolean): AppResult<DeviceSignInTicket>

    /**
     * Waits for the answer to the request behind [deviceSecret], however long that takes, and never returns
     * [DeviceSignInStatus.WAITING]. A failure means the connection was lost: the request may still be open, so ask again.
     * [onWaiting] runs once the server has said that it is.
     */
    suspend fun awaitAnswer(
        deviceSecret: String,
        onWaiting: suspend () -> Unit,
    ): AppResult<DeviceSignInStatus>

    /** Collects the session of whoever approved. It works once and stores nothing on this device. */
    suspend fun collect(deviceSecret: String): AppResult<AuthSession>

    /** The device that is showing [userCode]. */
    suspend fun find(userCode: String): AppResult<DeviceSignInDetails>

    /** Signs the device showing [userCode] in as the person whose library is open here, or turns it away. */
    suspend fun decide(
        userCode: String,
        approve: Boolean,
    ): AppResult<Unit>
}
