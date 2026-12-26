package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.AuthServiceAuthed
import com.calypsan.listenup.api.AuthServicePublic
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.DeviceSignInEvent
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/** Asking for a code and waiting for its answer, over the real channel with a stand-in service. */
class DeviceSignInRepositoryImplTest :
    FunSpec({
        val tv = DeviceInfo(deviceName = "Living Room TV")

        fun repository(service: AuthServicePublic) =
            DeviceSignInRepositoryImpl(
                asking = RpcChannel.forTest(service),
                answering = RpcChannel.forTest(mock<AuthServiceAuthed>()),
                deviceInfoProvider = { tv },
            )

        fun repositoryHearing(events: Flow<RpcEvent<DeviceSignInEvent>>): DeviceSignInRepositoryImpl {
            val service = mock<AuthServicePublic>()
            every { service.observeDeviceSignIn("secret") } returns events
            return repository(service)
        }

        fun heard(status: DeviceSignInStatus) = RpcEvent.Data(DeviceSignInEvent(status))

        test("the request says which device is asking and whether others use it") {
            runTest {
                val ticket = DeviceSignInTicket(userCode = "ABCD2345", deviceSecret = "secret", expiresAt = 1L)
                val service = mock<AuthServicePublic>()
                everySuspend { service.requestDeviceSignIn(tv, true) } returns AppResult.Success(ticket)

                repository(service).request(hasOthers = true) shouldBe AppResult.Success(ticket)
            }
        }

        test("waiting goes on until there is an answer") {
            runTest {
                var saidWaiting = 0
                for (answer in [DeviceSignInStatus.APPROVED, DeviceSignInStatus.DECLINED, DeviceSignInStatus.EXPIRED]) {
                    repositoryHearing(flowOf(heard(DeviceSignInStatus.WAITING), heard(answer)))
                        .awaitAnswer("secret") { saidWaiting++ } shouldBe AppResult.Success(answer)
                }
                saidWaiting shouldBe 3
            }
        }

        test("a connection lost while waiting is a failure, and never an answer") {
            runTest {
                val lost = TransportError.NetworkUnavailable()
                repositoryHearing(flowOf(heard(DeviceSignInStatus.WAITING), RpcEvent.Error(lost)))
                    .awaitAnswer("secret") {} shouldBe AppResult.Failure(lost)
                for (silence in [emptyFlow(), flowOf(heard(DeviceSignInStatus.WAITING))]) {
                    repositoryHearing(silence).awaitAnswer("secret") {}.shouldBeInstanceOf<AppResult.Failure>()
                }
            }
        }
    })
