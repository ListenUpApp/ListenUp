package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.RecordPositionResult
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.string.shouldContain

class SupersededPositionWriteTest :
    FunSpec({
        val request =
            RecordPositionRequest(
                bookId = "b1",
                positionMs = 100_000L,
                lastPlayedAt = 1_000L,
                finished = true,
                playbackSpeed = 1.0f,
                currentChapterId = null,
            )
        val stored =
            PlaybackPositionSyncPayload(
                id = "p1",
                bookId = "b1",
                positionMs = 50_000L,
                lastPlayedAt = 2_000L,
                finished = false,
                playbackSpeed = 1.0f,
                currentChapterId = null,
                revision = 1L,
                updatedAt = 0L,
                createdAt = 0L,
                deletedAt = null,
            )

        test("a landed write says nothing") {
            describeSupersededPositionWrite(
                request,
                RecordPositionResult(position = stored, accepted = true, serverNowMs = 0L),
                deviceNowMs = 0L,
            ).shouldBeNull()
        }

        test("a superseded write names both rows and the device's measured clock offset") {
            val line =
                describeSupersededPositionWrite(
                    request,
                    RecordPositionResult(position = stored, accepted = false, serverNowMs = 700_000L),
                    deviceNowMs = 100_000L,
                ).shouldNotBeNull()

            line shouldContain "book=b1"
            line shouldContain "finished=true"
            line shouldContain "server kept lastPlayedAt=2000 pos=50000"
            line shouldContain "deviceClockOffsetMs=600000"
        }

        test("a dismissal the server kept says nothing, though it claimed no newer listening") {
            val dismissal = request.copy(lastPlayedAt = 2_000L, finishedCardDismissedAt = 9_000L)

            describeSupersededPositionWrite(
                dismissal,
                RecordPositionResult(
                    position = stored.copy(finishedCardDismissedAt = 9_000L),
                    accepted = false,
                    serverNowMs = 0L,
                ),
                deviceNowMs = 0L,
            ).shouldBeNull()
        }

        test("times about parts the server kept say nothing either, and one it lacks does") {
            val discard = request.copy(lastPlayedAt = 2_000L, listeningCountsFrom = 9_000L, partsQuestionAt = 8_000L)

            fun lineFor(held: PlaybackPositionSyncPayload) =
                describeSupersededPositionWrite(
                    discard,
                    RecordPositionResult(position = held, accepted = false, serverNowMs = 0L),
                    deviceNowMs = 0L,
                )

            lineFor(stored.copy(listeningCountsFrom = 9_000L, partsQuestionAt = 8_500L)).shouldBeNull()
            lineFor(stored.copy(listeningCountsFrom = 9_000L)).shouldNotBeNull()
        }
    })
