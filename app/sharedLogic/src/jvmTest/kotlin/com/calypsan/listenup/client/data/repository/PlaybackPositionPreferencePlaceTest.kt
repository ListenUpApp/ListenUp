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
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

private val BOOK = BookId("b1")

/**
 * A preference changed on a book that is not playing says nothing about place: the stored row keeps its own, and a book
 * nobody has listened to does not become a claim that its listener is at the beginning.
 */
class PlaybackPositionPreferencePlaceTest :
    FunSpec({
        val placeless: List<PlaybackUpdate> =
            [
                PlaybackUpdate.Speed(positionMs = null, speed = 1.5f, custom = true),
                PlaybackUpdate.SpeedReset(positionMs = null, defaultSpeed = 1.25f),
                PlaybackUpdate.VolumeBoost(boostDb = 6f, custom = true, positionMs = null),
                PlaybackUpdate.BoostReset(defaultBoostDb = 3f, positionMs = null),
                PlaybackUpdate.MeasuredGain(gainDb = -2.5f, positionMs = null),
            ]

        test("a preference with no place keeps the stored one, here and in what is sent") {
            for (update in placeless) {
                withRepository { repo, db ->
                    db.playbackPositionDao().save(
                        PlaybackPositionEntity(
                            bookId = BOOK,
                            positionMs = 90_000L,
                            playbackSpeed = 1.0f,
                            updatedAt = 1_000L,
                            lastPlayedAt = 1_000L,
                        ),
                    )

                    repo.savePlaybackState(BOOK, update).shouldBeInstanceOf<AppResult.Success<Unit>>()

                    withClue(update) {
                        val row = db.storedRow()
                        row.positionMs shouldBe 90_000L
                        row.lastPlayedAt shouldBe 1_000L
                        db
                            .queuedRequests()
                            .shouldHaveSize(1)
                            .single()
                            .positionMs shouldBe 90_000L
                    }
                }
            }
        }

        test("a preference on a book never played is kept here, and sends no place to the server") {
            for (update in placeless) {
                withRepository { repo, db ->
                    repeat(2) { repo.savePlaybackState(BOOK, update).shouldBeInstanceOf<AppResult.Success<Unit>>() }

                    withClue(update) {
                        db.storedRow().lastPlayedAt shouldBe null
                        db.queuedRequests().shouldBeEmpty()
                    }
                }
            }
        }

        test("a preference set before the first play is sent with it") {
            withRepository { repo, db ->
                repo.savePlaybackState(BOOK, PlaybackUpdate.VolumeBoost(boostDb = 6f, custom = true, positionMs = null))
                repo.savePlaybackState(BOOK, PlaybackUpdate.PlaybackStarted(positionMs = 0L, speed = 1.0f))

                val request = db.queuedRequests().shouldHaveSize(1).single()
                request.volumeBoostDb shouldBe 6f
                request.hasCustomBoost shouldBe true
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

private suspend fun ListenUpDatabase.storedRow(): PlaybackPositionEntity = playbackPositionDao().get(BOOK).shouldNotBeNull()

private suspend fun ListenUpDatabase.queuedRequests(): List<RecordPositionRequest> =
    pendingOperationV2Dao()
        .observePending()
        .first()
        .map { contractJson.decodeFromString(RecordPositionRequest.serializer(), it.payload) }
