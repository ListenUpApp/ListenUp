package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.DeviceSignInDetails
import com.calypsan.listenup.api.dto.auth.DeviceSignInEvent
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.error.AuthError
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** What crosses the wire while one device signs another in. */
class DeviceSignInContractTest :
    FunSpec({
        test("a ticket, what the approver sees, and every state survive the wire") {
            val ticket = DeviceSignInTicket(userCode = "ABCD2345", deviceSecret = "s3cret", expiresAt = 1L)
            contractJson.decodeFromString<DeviceSignInTicket>(contractJson.encodeToString(ticket)) shouldBe ticket

            val details = DeviceSignInDetails(DeviceInfo(deviceName = "Living Room TV"), hasOthers = true, expiresAt = 1L)
            contractJson.decodeFromString<DeviceSignInDetails>(contractJson.encodeToString(details)) shouldBe details

            for (event in DeviceSignInStatus.entries.map(::DeviceSignInEvent)) {
                contractJson.decodeFromString<DeviceSignInEvent>(contractJson.encodeToString(event)) shouldBe event
            }
        }

        test("a state a newer server added reads as unknown") {
            contractJson.decodeFromString<DeviceSignInEvent>("""{"status":"SOMETHING_NEW"}""").status shouldBe
                DeviceSignInStatus.UNKNOWN
        }

        test("a refused code survives the wire, and asking again blindly doesn't help") {
            val error: AuthError = AuthError.DeviceSignInNotFound()
            contractJson.decodeFromString<AuthError>(contractJson.encodeToString(error)) shouldBe error
            error.isRetryable shouldBe false
        }
    })
