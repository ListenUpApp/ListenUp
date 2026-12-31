package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.db.partMarksOnSave
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

private val BOOK = BookId("b1")
private const val LISTENED_AT = 5_000L

/**
 * [PlaybackUpdate.RestingPlace] is a retry, not a claim: it is stored and sent only when it is newer than what the row
 * already records, dated by the moment the listener left it rather than by the moment it is saved.
 */
class PlaybackPositionRestingPlaceTest :
    FunSpec({
        fun listenedRow() =
            PlaybackPositionEntity(
                bookId = BOOK,
                positionMs = 90_000L,
                playbackSpeed = 1.25f,
                hasCustomSpeed = true,
                updatedAt = LISTENED_AT,
                lastPlayedAt = LISTENED_AT,
            )

        test("a place left after the stored listening is saved and sent, dated when it was left") {
            withRepository { repo, db ->
                db.playbackPositionDao().save(listenedRow())

                repo.save(PlaybackUpdate.RestingPlace(positionMs = 95_000L, observedAt = 6_000L, finished = false))

                val row = db.storedRow().shouldNotBeNull()
                row.positionMs shouldBe 95_000L
                row.lastPlayedAt shouldBe 6_000L
                val request = db.queuedRequests().shouldHaveSize(1).single()
                request.positionMs shouldBe 95_000L
                request.lastPlayedAt shouldBe 6_000L
                // The row's own speed: a resting player's session may never have known it.
                request.playbackSpeed shouldBe 1.25f
            }
        }

        test("a place left no later than the stored listening changes nothing and sends nothing") {
            withRepository { repo, db ->
                db.playbackPositionDao().save(listenedRow())

                for (observedAt in [LISTENED_AT - 1L, LISTENED_AT]) {
                    repo.save(PlaybackUpdate.RestingPlace(positionMs = 1_000L, observedAt = observedAt, finished = true))
                }

                db.storedRow() shouldBe listenedRow()
                db.queuedRequests().shouldBeEmpty()
            }
        }

        test("a place nobody saw the listener leave does not touch a stored row") {
            withRepository { repo, db ->
                db.playbackPositionDao().save(listenedRow())

                repo.save(PlaybackUpdate.RestingPlace(positionMs = 1_000L, observedAt = null, finished = false))

                db.storedRow() shouldBe listenedRow()
                db.queuedRequests().shouldBeEmpty()
            }
        }

        test("a place nobody saw the listener leave is the first record of a book with no row") {
            withRepository { repo, db ->
                val savedFrom = currentEpochMilliseconds()

                repo.save(PlaybackUpdate.RestingPlace(positionMs = 42_000L, observedAt = null, finished = false))

                val row = db.storedRow().shouldNotBeNull()
                row.positionMs shouldBe 42_000L
                row.lastPlayedAt.shouldNotBeNull() shouldBeGreaterThanOrEqual savedFrom
                db
                    .queuedRequests()
                    .shouldHaveSize(1)
                    .single()
                    .positionMs shouldBe 42_000L
            }
        }

        test("a row that has never recorded listening gives way to a place that was left") {
            withRepository { repo, db ->
                db.playbackPositionDao().save(listenedRow().copy(lastPlayedAt = null, updatedAt = 9_000L))

                repo.save(PlaybackUpdate.RestingPlace(positionMs = 95_000L, observedAt = 6_000L, finished = false))

                db.storedRow().shouldNotBeNull().positionMs shouldBe 95_000L
            }
        }

        test("a newer place in the end credits finishes the book on the day it was left") {
            withRepository { repo, db ->
                db.playbackPositionDao().save(listenedRow())

                repo.save(PlaybackUpdate.RestingPlace(positionMs = 100_000L, observedAt = 6_000L, finished = true))

                val row = db.storedRow().shouldNotBeNull()
                row.isFinished shouldBe true
                row.finishedAt shouldBe 6_000L
                val request = db.queuedRequests().shouldHaveSize(1).single()
                request.finished shouldBe true
                request.finishedAt shouldBe 6_000L
            }
        }

        test("a place in the end credits of a book with no row finishes it") {
            withRepository { repo, db ->
                repo.save(PlaybackUpdate.RestingPlace(positionMs = 100_000L, observedAt = 6_000L, finished = true))

                val row = db.storedRow().shouldNotBeNull()
                row.isFinished shouldBe true
                row.finishedAt shouldBe 6_000L
                row.lastPlayedAt shouldBe 6_000L
            }
        }

        test("a newer place in a finished book keeps it finished on its first date") {
            withRepository { repo, db ->
                db.playbackPositionDao().save(listenedRow().copy(isFinished = true, finishedAt = 4_000L))

                repo.save(PlaybackUpdate.RestingPlace(positionMs = 95_000L, observedAt = 6_000L, finished = false))
                repo.save(PlaybackUpdate.RestingPlace(positionMs = 100_000L, observedAt = 7_000L, finished = true))

                val row = db.storedRow().shouldNotBeNull()
                row.isFinished shouldBe true
                row.finishedAt shouldBe 4_000L
            }
        }
    })

private fun withRepository(block: suspend (PlaybackPositionRepositoryImpl, ListenUpDatabase) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            val repository =
                PlaybackPositionRepositoryImpl(
                    dao = db.playbackPositionDao(),
                    partMarks = partMarksOnSave(db),
                    transactionRunner = RoomTransactionRunner(db),
                    pendingQueue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = { AppResult.Success(Unit) },
                        ),
                    authSession = FakeAuthSession(userId = "u1"),
                    serverSupport = FakeServerSupport(),
                    deviceInfo = { DeviceInfo(deviceName = "Test phone") },
                )
            block(repository, db)
        } finally {
            db.close()
        }
    }

private suspend fun PlaybackPositionRepositoryImpl.save(update: PlaybackUpdate) {
    savePlaybackState(BOOK, update).shouldBeInstanceOf<AppResult.Success<Unit>>()
}

private suspend fun ListenUpDatabase.storedRow(): PlaybackPositionEntity? = playbackPositionDao().get(BOOK)

private suspend fun ListenUpDatabase.queuedRequests(): List<RecordPositionRequest> =
    pendingOperationV2Dao()
        .observePending()
        .first()
        .map { contractJson.decodeFromString(RecordPositionRequest.serializer(), it.payload) }
