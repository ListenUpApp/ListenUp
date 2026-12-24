package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.RecordPositionRequest
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain

/**
 * [RecordPositionRequest.undoesRelisten] is additive both ways: a write from a client that predates it, or queued
 * before that client was updated, undoes nothing, and a server that predates it reads the rest of the request.
 */
class RecordPositionUndoContractTest :
    FunSpec({
        val saved =
            RecordPositionRequest(
                bookId = "b1",
                positionMs = 0L,
                lastPlayedAt = 5L,
                finished = true,
                playbackSpeed = 1.0f,
                currentChapterId = null,
                finishedAt = 5L,
            )

        fun encode(request: RecordPositionRequest) = contractJson.encodeToString(RecordPositionRequest.serializer(), request)

        fun decode(json: String) = contractJson.decodeFromString(RecordPositionRequest.serializer(), json)

        test("an undo and the device it was made on survive the wire") {
            val undo = saved.copy(undoesRelisten = true, deviceLabel = "Phone")

            decode(encode(undo)) shouldBe undo
        }

        test("a write queued before the field existed undoes nothing, and an ordinary one still looks the same") {
            val queued =
                """{"bookId":"b1","positionMs":0,"lastPlayedAt":5,"finished":true,""" +
                    """"playbackSpeed":1.0,"currentChapterId":null,"finishedAt":5}"""

            decode(queued) shouldBe saved
            encode(saved) shouldNotContain "undoesRelisten"
            encode(saved) shouldNotContain "deviceLabel"
        }

        test("a reader that does not know a field ignores it") {
            decode(encode(saved).dropLast(1) + ""","aFieldFromLater":true}""") shouldBe saved
        }
    })
