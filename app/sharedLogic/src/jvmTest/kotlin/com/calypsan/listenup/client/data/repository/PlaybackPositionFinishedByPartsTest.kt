package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.db.partMarksOnSave
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

private val TALES = BookId("tales")

/** [PlaybackUpdate.FinishedByParts] is saved after the reader said it, and counts from when they did. */
class PlaybackPositionFinishedByPartsTest :
    FunSpec({
        test("a page left open past midnight keeps the day the reader finished on") {
            finishRig {
                val yesterday = System.currentTimeMillis() - 1.days.inWholeMilliseconds
                stores(lastPlayedAt = yesterday - 1)

                save(PlaybackUpdate.FinishedByParts(yesterday))

                row().run {
                    isFinished shouldBe true
                    finishedAt shouldBe yesterday
                    partsQuestionAt shouldBe yesterday
                    lastPlayedAt shouldBe yesterday
                }
                sent().run {
                    finished shouldBe true
                    finishedAt shouldBe yesterday
                    partsQuestionAt shouldBe yesterday
                    lastPlayedAt shouldBe yesterday
                    finishRecordedAt shouldBe yesterday
                }
            }
        }

        test("this device's own late save doesn't stop it, and the server is told of the finish last") {
            finishRig {
                stores(lastPlayedAt = 900)
                save(PlaybackUpdate.PlaybackPaused(positionMs = 9_000, speed = 1f))
                val savedAt = sent().lastPlayedAt
                val said = savedAt - 5

                save(PlaybackUpdate.FinishedByParts(said))

                row().run {
                    isFinished shouldBe true
                    finishedAt shouldBe said
                }
                sent().run {
                    finished shouldBe true
                    finishedAt shouldBe said
                    lastPlayedAt shouldBe savedAt + 1
                }
            }
        }

        test("nor does a new speed, once the server has said it back") {
            finishRig {
                stores(lastPlayedAt = 900)
                save(PlaybackUpdate.Speed(positionMs = null, speed = 2f, custom = true))
                val savedAt = sent().lastPlayedAt
                stores(lastPlayedAt = savedAt)

                save(PlaybackUpdate.FinishedByParts(savedAt - 5))

                row().isFinished shouldBe true
                sent().lastPlayedAt shouldBe savedAt + 1
            }
        }

        test("listening on another device that came in since wins, and nothing is saved or sent") {
            finishRig {
                stores(lastPlayedAt = 2_000)
                val onPhone = row()

                save(PlaybackUpdate.FinishedByParts(1_000))

                row() shouldBe onPhone
                queued() shouldBe []
            }
        }

        test("it still wins once this device has saved something of its own over it") {
            finishRig {
                val said = System.currentTimeMillis() - 1_000
                stores(lastPlayedAt = said + 1)
                save(PlaybackUpdate.Speed(positionMs = null, speed = 2f, custom = true))
                // The server says the new speed back, with this device's own stamp on the row.
                stores(lastPlayedAt = sent().lastPlayedAt)

                save(PlaybackUpdate.FinishedByParts(said))

                row().run {
                    isFinished shouldBe false
                    partsQuestionAt shouldBe null
                }
                sent().finished shouldBe false
            }
        }

        test("listening on another device before the reader said it doesn't stop it") {
            finishRig {
                stores(lastPlayedAt = 999)
                save(PlaybackUpdate.FinishedByParts(1_000))
                row().isFinished shouldBe true
            }
        }
    })

private class FinishRig {
    val db = createInMemoryTestDatabase()
    private val positions =
        PlaybackPositionRepositoryImpl(
            dao = db.playbackPositionDao(),
            partMarks = partMarksOnSave(db),
            transactionRunner = RoomTransactionRunner(db),
            pendingQueue = PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = { AppResult.Success(Unit) }),
            authSession = FakeAuthSession(userId = "u1"),
            serverSupport = FakeServerSupport(),
            deviceInfo = { DeviceInfo(deviceName = "Test television") },
        )

    suspend fun save(update: PlaybackUpdate) {
        positions.savePlaybackState(TALES, update) shouldBe AppResult.Success(Unit)
    }

    /** A place comes in from the server. */
    suspend fun stores(lastPlayedAt: Long) =
        db.playbackPositionDao().save(
            PlaybackPositionEntity(
                bookId = TALES,
                positionMs = 9_000,
                playbackSpeed = 1f,
                updatedAt = lastPlayedAt,
                lastPlayedAt = lastPlayedAt,
            ),
        )

    suspend fun row() = db.playbackPositionDao().get(TALES).shouldNotBeNull()

    suspend fun queued(): List<RecordPositionRequest> =
        db
            .pendingOperationV2Dao()
            .observePending()
            .first()
            .map { contractJson.decodeFromString(RecordPositionRequest.serializer(), it.payload) }

    suspend fun sent(): RecordPositionRequest = queued().single()
}

private fun finishRig(block: suspend FinishRig.() -> Unit) =
    runTest {
        val rig = FinishRig()
        try {
            rig.block()
        } finally {
            rig.db.close()
        }
    }
