@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.result.AppResult

/**
 * The PIN of the person signed in. It is kept on their account, so it works on every device they add, and each device
 * holds a copy to check offline. Neither ever holds the PIN itself.
 *
 * A PIN is four digits. It opens a profile that is already on a device and never signs anyone in.
 */
interface ProfilePinRepository {
    /** Sets [pin], proven by the account's [password]: a first PIN, or a new one for someone who forgot theirs. */
    suspend fun setWithPassword(
        pin: String,
        password: String,
    ): AppResult<Unit>

    /** Changes the PIN from [currentPin] to [newPin]. */
    suspend fun change(
        currentPin: String,
        newPin: String,
    ): AppResult<Unit>

    /** Brings this device's copy up to date with the account. Does nothing on a server without PINs. */
    suspend fun refresh(): AppResult<Unit>

    /** Removes this device's copy, for sign-out. The account keeps its PIN. */
    suspend fun forgetOnThisDevice()
}
