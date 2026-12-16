package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.preferences.BedtimePreferencesDto
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.dto.preferences.UserPreferencesDto
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * The user-preferences DTOs cross the RPC wire; round-trip them through the contract JSON to
 * guard against serialization drift (field names, nullability, defaults).
 */
class UserPreferencesDtoContractTest :
    FunSpec({
        val json = contractJson

        test("UserPreferencesDto round-trips") {
            val dto =
                UserPreferencesDto(
                    defaultPlaybackSpeed = 1.5f,
                    defaultSkipForwardSec = 30,
                    defaultSkipBackwardSec = 10,
                    defaultSleepTimerMin = 20,
                    shakeToResetSleepTimer = true,
                )
            json.decodeFromString(UserPreferencesDto.serializer(), json.encodeToString(UserPreferencesDto.serializer(), dto)) shouldBe dto
        }

        test("UpdateUserPreferencesRequest round-trips with nulls (partial patch)") {
            val patch = UpdateUserPreferencesRequest(defaultPlaybackSpeed = 2.0f)
            val decoded =
                json.decodeFromString(
                    UpdateUserPreferencesRequest.serializer(),
                    json.encodeToString(UpdateUserPreferencesRequest.serializer(), patch),
                )
            decoded shouldBe patch
            decoded.defaultSkipForwardSec shouldBe null
        }

        test("bedtime round-trips, including end of chapter as a null length") {
            val dto = BedtimePreferencesDto(enabled = true, startMinute = 1320, endMinute = 420, sleepMinutes = null)
            json.decodeFromString(BedtimePreferencesDto.serializer(), json.encodeToString(BedtimePreferencesDto.serializer(), dto)) shouldBe
                dto
        }

        test("a preferences payload from a server without bedtime reads as bedtime off at the stock window") {
            val legacy =
                """{"defaultPlaybackSpeed":1.0,"defaultSkipForwardSec":30,"defaultSkipBackwardSec":10,"shakeToResetSleepTimer":false}"""
            json.decodeFromString(UserPreferencesDto.serializer(), legacy).bedtime shouldBe BedtimePreferencesDto()
        }

        test("an update carries clearDefaultSleepTimer and a whole bedtime block") {
            val req = UpdateUserPreferencesRequest(clearDefaultSleepTimer = true, bedtime = BedtimePreferencesDto(enabled = true))
            json.decodeFromString(
                UpdateUserPreferencesRequest.serializer(),
                json.encodeToString(UpdateUserPreferencesRequest.serializer(), req),
            ) shouldBe req
        }
    })
