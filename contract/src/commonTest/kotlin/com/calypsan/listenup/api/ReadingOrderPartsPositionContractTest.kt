package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/** What a position says about the parts of its book rides under stable names, and is additive in both directions. */
class ReadingOrderPartsPositionContractTest :
    FunSpec({
        val names =
            [
                """{"readingOrderEntryId":"p1"}""",
                """{"listeningCountsFrom":7}""",
                """{"partsQuestionAt":8}""",
            ].map { it.removeSurrounding("{", "}") }

        test("the request carries the part, the start of counting and the answer") {
            val request =
                RecordPositionRequest(
                    bookId = "b1",
                    positionMs = 9_000L,
                    lastPlayedAt = 5L,
                    finished = false,
                    playbackSpeed = 1.0f,
                    currentChapterId = null,
                    readingOrderEntryId = "p1",
                    listeningCountsFrom = 7L,
                    partsQuestionAt = 8L,
                )
            val json = contractJson.encodeToString(request)

            names.forEach { json shouldContain it }
            contractJson.decodeFromString<RecordPositionRequest>(json) shouldBe request
        }

        test("the time a finish was made is sent under its own name, and only the request has it") {
            val request =
                RecordPositionRequest(
                    bookId = "b1",
                    positionMs = 0L,
                    lastPlayedAt = 5L,
                    finished = true,
                    playbackSpeed = 1.0f,
                    currentChapterId = null,
                    finishRecordedAt = 4L,
                )
            val json = contractJson.encodeToString(request)

            json shouldContain "\"finishRecordedAt\":4"
            contractJson.decodeFromString<RecordPositionRequest>(json) shouldBe request
            // Left out when an app has nothing to say, so an older server sees the request it knows.
            val without = request.copy(finishRecordedAt = null)
            contractJson.encodeToString(without) shouldNotContain "finishRecordedAt"
            contractJson.decodeFromString<RecordPositionRequest>(contractJson.encodeToString(without)) shouldBe without
        }

        test("so does the stored position") {
            val payload =
                PlaybackPositionSyncPayload(
                    id = "p1",
                    bookId = "b1",
                    positionMs = 9_000L,
                    lastPlayedAt = 5L,
                    finished = false,
                    playbackSpeed = 1.0f,
                    currentChapterId = null,
                    readingOrderEntryId = "p1",
                    listeningCountsFrom = 7L,
                    partsQuestionAt = 8L,
                    revision = 3L,
                    updatedAt = 6L,
                    createdAt = 1L,
                    deletedAt = null,
                )
            val json = contractJson.encodeToString(payload)

            names.forEach { json shouldContain it }
            contractJson.decodeFromString<PlaybackPositionSyncPayload>(json) shouldBe payload
        }

        test("a request from an app that doesn't know parts names none") {
            val legacy =
                contractJson.decodeFromString<RecordPositionRequest>(
                    """{"bookId":"b1","positionMs":0,"lastPlayedAt":5,"finished":true,"playbackSpeed":1.0,"currentChapterId":null}""",
                )

            [legacy.readingOrderEntryId, legacy.listeningCountsFrom, legacy.partsQuestionAt] shouldBe [null, null, null]
            legacy.finishRecordedAt shouldBe null
        }

        test("neither does a position from a server that doesn't") {
            val legacy =
                contractJson.decodeFromString<PlaybackPositionSyncPayload>(
                    """{"id":"p1","bookId":"b1","positionMs":0,"lastPlayedAt":5,"finished":true,"playbackSpeed":1.0,""" +
                        """"currentChapterId":null,"revision":1,"updatedAt":1,"createdAt":1,"deletedAt":null}""",
                )

            [legacy.readingOrderEntryId, legacy.listeningCountsFrom, legacy.partsQuestionAt] shouldBe [null, null, null]
        }
    })
