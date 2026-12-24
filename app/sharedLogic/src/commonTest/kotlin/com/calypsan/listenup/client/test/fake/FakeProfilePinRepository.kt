package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository

/** Remembers whether this device still holds a PIN. */
internal class FakeProfilePinRepository(
    var onThisDevice: Boolean = false,
) : ProfilePinRepository {
    override suspend fun setWithPassword(
        pin: String,
        password: String,
    ): AppResult<Unit> = kept()

    override suspend fun change(
        currentPin: String,
        newPin: String,
    ): AppResult<Unit> = kept()

    override suspend fun refresh(): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun forgetOnThisDevice() {
        onThisDevice = false
    }

    private fun kept(): AppResult<Unit> {
        onThisDevice = true
        return AppResult.Success(Unit)
    }
}
