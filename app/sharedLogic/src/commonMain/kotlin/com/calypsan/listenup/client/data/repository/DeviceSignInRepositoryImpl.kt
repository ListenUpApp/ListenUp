package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.AuthServiceAuthed
import com.calypsan.listenup.api.AuthServicePublic
import com.calypsan.listenup.api.dto.auth.AuthSession
import com.calypsan.listenup.api.dto.auth.DeviceSignInDetails
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.domain.repository.DeviceSignInRepository
import kotlinx.coroutines.flow.firstOrNull

/** [DeviceSignInRepository] over the two halves of the auth service: [asking] needs no session, and [answering] does. */
internal class DeviceSignInRepositoryImpl(
    private val asking: RpcChannel<AuthServicePublic>,
    private val answering: RpcChannel<AuthServiceAuthed>,
    private val deviceInfoProvider: DeviceInfoProvider,
) : DeviceSignInRepository {
    override suspend fun request(hasOthers: Boolean): AppResult<DeviceSignInTicket> =
        // Asking twice only leaves a code nobody saw, which expires.
        asking.call(idempotent = true) { it.requestDeviceSignIn(deviceInfoProvider.current(), hasOthers) }

    override suspend fun awaitAnswer(
        deviceSecret: String,
        onWaiting: suspend () -> Unit,
    ): AppResult<DeviceSignInStatus> {
        val last =
            asking
                .stream { it.observeDeviceSignIn(deviceSecret) }
                .firstOrNull { event ->
                    val waiting = event is RpcEvent.Data && event.value.status == DeviceSignInStatus.WAITING
                    if (waiting) onWaiting()
                    !waiting
                }
        return when (last) {
            is RpcEvent.Data -> AppResult.Success(last.value.status)
            is RpcEvent.Error -> AppResult.Failure(last.error)
            null, RpcEvent.Complete -> AppResult.Failure(TransportError.NetworkUnavailable(debugInfo = "no answer"))
        }
    }

    override suspend fun collect(deviceSecret: String): AppResult<AuthSession> =
        asking.call { it.collectDeviceSignIn(deviceSecret) }

    override suspend fun find(userCode: String): AppResult<DeviceSignInDetails> =
        answering.call(idempotent = true) { it.findDeviceSignIn(userCode) }

    override suspend fun decide(
        userCode: String,
        approve: Boolean,
    ): AppResult<Unit> = answering.call { it.decideDeviceSignIn(userCode, approve) }
}
