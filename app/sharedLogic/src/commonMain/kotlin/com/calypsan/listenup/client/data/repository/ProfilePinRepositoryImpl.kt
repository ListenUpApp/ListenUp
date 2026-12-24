package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.ProfileService
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.profile.PinProof
import com.calypsan.listenup.api.dto.profile.PinRecord
import com.calypsan.listenup.api.dto.profile.SetPinRequest
import com.calypsan.listenup.api.error.ProfileError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.data.profile.isPin
import com.calypsan.listenup.client.data.profile.keyFor
import com.calypsan.listenup.client.data.profile.newPinRecord
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/** [ProfilePinRepository] over [ProfileService], with this device's copy in [lock]. */
internal class ProfilePinRepositoryImpl(
    private val channel: RpcChannel<ProfileService>,
    private val lock: ProfilePinLock,
    private val serverSupport: ServerSupport,
    private val hashing: CoroutineDispatcher = Dispatchers.Default,
) : ProfilePinRepository {
    /** So a refresh that read the old PIN can't write it back over one set meanwhile. */
    private val oneAtATime = Mutex()

    override suspend fun setWithPassword(
        pin: String,
        password: String,
    ): AppResult<Unit> = oneAtATime.withLock { set(pin, PinProof.AccountPassword(password)) }

    override suspend fun change(
        currentPin: String,
        newPin: String,
    ): AppResult<Unit> =
        oneAtATime.withLock {
            // Asked for, not read from this device: the PIN may have been changed on another one since.
            when (val stored = channel.call(idempotent = true) { it.getMyPin() }) {
                is AppResult.Failure -> {
                    stored
                }

                is AppResult.Success -> {
                    val record = stored.data ?: return@withLock AppResult.Failure(ProfileError.WrongPin())
                    set(newPin, PinProof.CurrentPin(withContext(hashing) { record.keyFor(currentPin) }))
                }
            }
        }

    override suspend fun refresh(): AppResult<Unit> {
        if (!serverSupport.supports(ServerFeature.PROFILE_PIN)) return AppResult.Success(Unit)
        return oneAtATime.withLock {
            when (val stored = channel.call(idempotent = true) { it.getMyPin() }) {
                is AppResult.Failure -> {
                    stored
                }

                is AppResult.Success -> {
                    keepOnThisDevice(stored.data)
                    AppResult.Success(Unit)
                }
            }
        }
    }

    override suspend fun forgetOnThisDevice() = lock.forget()

    private suspend fun set(
        pin: String,
        proof: PinProof,
    ): AppResult<Unit> {
        if (!isPin(pin)) return AppResult.Failure(ValidationError(message = "A PIN is four digits.", field = "pin"))
        val record = withContext(hashing) { newPinRecord(pin) }
        val result = channel.call { it.setMyPin(SetPinRequest(pin = record, proof = proof)) }
        if (result is AppResult.Success) keepOnThisDevice(record)
        return result
    }

    /** The account already has it, so a device that can't store it now is not a failure: the next refresh tries again. */
    private suspend fun keepOnThisDevice(record: PinRecord?) {
        try {
            if (record == null) lock.forget() else lock.keep(record)
        } catch (e: SecureStorageUnavailableException) {
            logger.warn(e) { "Couldn't store the PIN on this device" }
        }
    }
}
