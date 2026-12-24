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
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** [PlaybackUpdate.PutBack] returns a book to a place it held before a jump, here and on the server. */
class PlaybackPositionPutBackTest :
    FunSpec({
        val book = BookId("b1")

        suspend fun ListenUpDatabase.row() = playbackPositionDao().get(book)

        suspend fun ListenUpDatabase.queued(): List<RecordPositionRequest> =
            pendingOperationV2Dao().observePending().first().map {
                contractJson.decodeFromString(RecordPositionRequest.serializer(), it.payload)
            }

        fun putBackTest(block: suspend (ListenUpDatabase, PlaybackPositionRepositoryImpl) -> Unit) =
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    block(
                        db,
                        PlaybackPositionRepositoryImpl(
                            dao = db.playbackPositionDao(),
                            transactionRunner = RoomTransactionRunner(db),
                            pendingQueue =
                                PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = { AppResult.Success(Unit) }),
                            authSession = FakeAuthSession(userId = "u1"),
                            deviceInfo = { DeviceInfo(deviceName = "Test phone") },
                        ),
                    )
                } finally {
                    db.close()
                }
            }

        fun savedRow(
            finishedAt: Long? = null,
            isFinished: Boolean = finishedAt != null,
        ) = PlaybackPositionEntity(
            bookId = book,
            positionMs = 9_000L,
            playbackSpeed = 1.25f,
            hasCustomSpeed = true,
            updatedAt = 1_000L,
            lastPlayedAt = 1_000L,
            isFinished = isFinished,
            finishedAt = finishedAt,
            startedAt = 500L,
        )

        suspend fun PlaybackPositionRepositoryImpl.place() = (get(book) as AppResult.Success).data

        test("the place goes back and the queued write carries it") {
            putBackTest { db, repo ->
                db.playbackPositionDao().save(savedRow())
                val place = repo.place()
                repo.savePlaybackState(book, PlaybackUpdate.PeriodicUpdate(positionMs = 77_000L, speed = 1.25f))

                repo.savePlaybackState(book, PlaybackUpdate.PutBack(place))

                db.row().shouldNotBeNull().positionMs shouldBe 9_000L
                db.queued().single().positionMs shouldBe 9_000L
            }
        }

        test("it is newer than everything the jump saved, even from a clock that ran ahead") {
            putBackTest { db, repo ->
                val ahead = 9_999_999_999_999L
                db.playbackPositionDao().save(savedRow())
                val place = repo.place()
                db.playbackPositionDao().save(savedRow().copy(positionMs = 77_000L, lastPlayedAt = ahead))

                repo.savePlaybackState(book, PlaybackUpdate.PutBack(place))

                db
                    .row()
                    .shouldNotBeNull()
                    .lastPlayedAt
                    .shouldNotBeNull() shouldBeGreaterThan ahead
                db.queued().single().lastPlayedAt shouldBeGreaterThan ahead
            }
        }

        test("it is no newer than that, so a place another device got to since is") {
            putBackTest { db, repo ->
                db.playbackPositionDao().save(savedRow())

                repo.savePlaybackState(book, PlaybackUpdate.PutBack(repo.place()))

                db.row().shouldNotBeNull().lastPlayedAt shouldBe 1_001L
                db.queued().single().lastPlayedAt shouldBe 1_001L
            }
        }

        test("a finished book is finished again on the day it was, with its start") {
            putBackTest { db, repo ->
                db.playbackPositionDao().save(savedRow(finishedAt = 900L))
                val place = repo.place()
                repo.restartBook(book)

                repo.savePlaybackState(book, PlaybackUpdate.PutBack(place))

                db.row().shouldNotBeNull().run { [isFinished, finishedAt, startedAt] } shouldBe [true, 900L, 500L]
                db.queued().single().run { [finished, finishedAt] } shouldBe [true, 900L]
            }
        }

        test("only a finish put back says that it undoes a re-listen, and on which device") {
            [900L to "Test phone", null to null].forEach { [finishedAt, undoneOn] ->
                putBackTest { db, repo ->
                    db.playbackPositionDao().save(savedRow(finishedAt = finishedAt))
                    val place = repo.place()
                    repo.restartBook(book)

                    repo.savePlaybackState(book, PlaybackUpdate.PutBack(place))

                    db.queued().single().run { [undoesRelisten, deviceLabel] } shouldBe [undoneOn != null, undoneOn]
                }
            }
        }

        test("a write that takes the place of a queued undo still says it is one, until the book is started again") {
            putBackTest { db, repo ->
                db.playbackPositionDao().save(savedRow(finishedAt = 900L))
                val place = repo.place()
                repo.restartBook(book)
                repo.savePlaybackState(book, PlaybackUpdate.PutBack(place))

                repo.savePlaybackState(book, PlaybackUpdate.Speed(positionMs = 9_000L, speed = 2f, custom = true))
                db.queued().single().run { [playbackSpeed, undoesRelisten, deviceLabel] } shouldBe [2f, true, "Test phone"]

                repo.restartBook(book)
                db.queued().single().run { [undoesRelisten, deviceLabel] } shouldBe [false, null]
            }
        }

        test("a finish that never had a day goes back to the day it was last played, not today") {
            putBackTest { db, repo ->
                db.playbackPositionDao().save(savedRow(isFinished = true))
                val place = repo.place()
                repo.restartBook(book)

                repo.savePlaybackState(book, PlaybackUpdate.PutBack(place))

                db.queued().single().finishedAt shouldBe 1_000L
            }
        }

        test("the listener's speed for the book is left as it is") {
            putBackTest { db, repo ->
                db.playbackPositionDao().save(savedRow())
                val place = repo.place()
                repo.savePlaybackState(book, PlaybackUpdate.Speed(positionMs = 77_000L, speed = 2f, custom = true))

                repo.savePlaybackState(book, PlaybackUpdate.PutBack(place))

                db.row().shouldNotBeNull().playbackSpeed shouldBe 2f
            }
        }

        test("a book that had no place is unstarted again") {
            putBackTest { db, repo ->
                repo.savePlaybackState(book, PlaybackUpdate.PlaybackStarted(positionMs = 77_000L, speed = 1f))

                repo.savePlaybackState(book, PlaybackUpdate.PutBack(place = null))

                db.row().shouldNotBeNull().run {
                    positionMs shouldBe 0L
                    startedAt.shouldBeNull()
                }
            }
        }

        test("with no row to put back, nothing is written and nothing is queued") {
            putBackTest { db, repo ->
                repo.savePlaybackState(book, PlaybackUpdate.PutBack(place = null))

                db.row().shouldBeNull()
                db.queued().shouldBeEmpty()
            }
        }
    })
