package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.MAX_RETRYABLE_ATTEMPTS
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.BookId
import dev.mokkery.MockMode
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Pins the fix for the offline discard/restart gap: both user-command resets
 * enqueue an Upsert of the reset row (positionMs=0, finished=false, lastPlayedAt=now)
 * so the server learns about the reset without waiting for the next playback write.
 */
class PlaybackPositionOutboxTest :
    FunSpec({

        fun playedEntity(bookId: BookId) =
            PlaybackPositionEntity(
                bookId = bookId,
                positionMs = 90_000L,
                playbackSpeed = 1.25f,
                hasCustomSpeed = true,
                updatedAt = 1_000L,
                syncedAt = 1_000L,
                lastPlayedAt = 1_000L,
                isFinished = false,
                finishedAt = null,
                startedAt = 500L,
            )

        fun finishedEntity(bookId: BookId) =
            playedEntity(bookId).copy(
                isFinished = true,
                finishedAt = 900L,
            )

        fun repoAgainst(db: ListenUpDatabase): PlaybackPositionRepositoryImpl =
            PlaybackPositionRepositoryImpl(
                dao = db.playbackPositionDao(),
                partMarks = PartMarksAtFinish(db.readingOrderPartMarkDao(), db.bookDao()),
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

        suspend fun singleQueuedRequest(db: ListenUpDatabase): RecordPositionRequest {
            val ops = db.pendingOperationV2Dao().observePending().first()
            ops shouldHaveSize 1
            ops.single().domainName shouldBe "playback_positions"
            ops.single().opType shouldBe "upsert"
            return contractJson.decodeFromString(RecordPositionRequest.serializer(), ops.single().payload)
        }

        // A repo whose outbox enqueue always throws — the DAO insert blows up mid-transaction.
        fun failingEnqueueRepoAgainst(db: ListenUpDatabase): PlaybackPositionRepositoryImpl {
            val throwingDao =
                mock<PendingOperationV2Dao>(MockMode.autofill) {
                    everySuspend { insert(any()) } throws RuntimeException("outbox insert boom")
                }
            return PlaybackPositionRepositoryImpl(
                dao = db.playbackPositionDao(),
                partMarks = PartMarksAtFinish(db.readingOrderPartMarkDao(), db.bookDao()),
                transactionRunner = RoomTransactionRunner(db),
                pendingQueue = PendingOperationQueue(dao = throwingDao, sender = { AppResult.Success(Unit) }),
                authSession = FakeAuthSession(userId = "u1"),
                serverSupport = FakeServerSupport(),
                deviceInfo = { DeviceInfo(deviceName = "Test phone") },
            )
        }

        // F11: the Room merge and the outbox enqueue must commit atomically. Both these tests would
        // fail if the enqueue were a separate post-commit step (a crash between them would strand
        // the newest position local-only — catch-up is inbound-only and NewerWins shields the row).

        test("position write and outbox enqueue are atomic — a failed enqueue rolls back the local write") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = failingEnqueueRepoAgainst(db)
                    val bookId = BookId("b1")
                    // Seed a known row (positionMs=90_000). The Position handler updates it in-txn, then
                    // the enqueue throws — proving atomicity requires the UPDATE to be undone.
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.Position(positionMs = 5_000L, speed = 1.25f))
                        .shouldBeInstanceOf<AppResult.Failure>()

                    // The whole transaction rolled back: the row keeps its pre-update position and no op queued.
                    db
                        .playbackPositionDao()
                        .get(bookId)
                        .shouldNotBeNull()
                        .positionMs shouldBe 90_000L
                    db.pendingOperationV2Dao().observePending().first() shouldHaveSize 0
                } finally {
                    db.close()
                }
            }
        }

        test("a successful save persists BOTH the local position row and the queued op") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.Position(positionMs = 5_000L, speed = 1.25f))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    db
                        .playbackPositionDao()
                        .get(bookId)
                        .shouldNotBeNull()
                        .positionMs shouldBe 5_000L
                    db.pendingOperationV2Dao().observePending().first() shouldHaveSize 1
                } finally {
                    db.close()
                }
            }
        }

        test("a Speed write queues hasCustomSpeed=true and a SpeedReset queues false") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId).copy(hasCustomSpeed = false))

                    repo
                        .savePlaybackState(
                            bookId,
                            PlaybackUpdate.Speed(positionMs = 90_000L, speed = 1.5f, custom = true),
                        ).shouldBeInstanceOf<AppResult.Success<*>>()
                    singleQueuedRequest(db).hasCustomSpeed shouldBe true

                    db.pendingOperationV2Dao().deleteAll()

                    repo
                        .savePlaybackState(
                            bookId,
                            PlaybackUpdate.SpeedReset(defaultSpeed = 1.0f, positionMs = 90_000L),
                        ).shouldBeInstanceOf<AppResult.Success<*>>()
                    singleQueuedRequest(db).hasCustomSpeed shouldBe false
                } finally {
                    db.close()
                }
            }
        }

        test("discardProgress enqueues an upsert of the reset position") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo.discardProgress(bookId).shouldBeInstanceOf<AppResult.Success<*>>()

                    val request = singleQueuedRequest(db)
                    request.positionMs shouldBe 0L
                    request.finished shouldBe false
                } finally {
                    db.close()
                }
            }
        }

        test("a re-listen that begins elsewhere than the start is sent there, not finished") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId).copy(isFinished = true))

                    repo.savePlaybackState(bookId, PlaybackUpdate.Restart(positionMs = 12_000L)).shouldBeInstanceOf<AppResult.Success<*>>()

                    singleQueuedRequest(db).run { [positionMs, finished] } shouldBe [12_000L, false]
                } finally {
                    db.close()
                }
            }
        }

        test("restartBook enqueues an upsert of the reset position") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo.restartBook(bookId).shouldBeInstanceOf<AppResult.Success<*>>()

                    val request = singleQueuedRequest(db)
                    request.positionMs shouldBe 0L
                    request.finished shouldBe false
                } finally {
                    db.close()
                }
            }
        }

        test("discardProgress with no local row enqueues nothing") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    repo.discardProgress(BookId("missing")).shouldBeInstanceOf<AppResult.Success<*>>()
                    db.pendingOperationV2Dao().observePending().first() shouldHaveSize 0
                } finally {
                    db.close()
                }
            }
        }

        test("PeriodicUpdate on a finished book keeps finished=true in the enqueued request") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(finishedEntity(bookId))

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.PeriodicUpdate(positionMs = 5_000L, speed = 1.25f))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    singleQueuedRequest(db).finished shouldBe true
                } finally {
                    db.close()
                }
            }
        }

        test("Position on a finished book keeps finished=true in the enqueued request") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(finishedEntity(bookId))

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.Position(positionMs = 5_000L, speed = 1.25f))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    singleQueuedRequest(db).finished shouldBe true
                } finally {
                    db.close()
                }
            }
        }

        test("PlaybackStarted on a finished book keeps finished=true in the enqueued request") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(finishedEntity(bookId))

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.PlaybackStarted(positionMs = 5_000L, speed = 1.25f))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    singleQueuedRequest(db).finished shouldBe true
                } finally {
                    db.close()
                }
            }
        }

        test("Position on an unfinished book enqueues finished=false") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.Position(positionMs = 5_000L, speed = 1.25f))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    singleQueuedRequest(db).finished shouldBe false
                } finally {
                    db.close()
                }
            }
        }

        test("Position with no local row enqueues finished=false") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("missing")

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.Position(positionMs = 5_000L, speed = 1.25f))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    singleQueuedRequest(db).finished shouldBe false
                } finally {
                    db.close()
                }
            }
        }

        // "Mark as finished" lets the reader pick the day they started. That day — and only a picked
        // one — rides the request, so the server can date the read by it; a start the reader left
        // alone (null here) claims nothing, and no other write ever carries the locally-kept start.

        test("marking finished with a picked start sends that start") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo
                        .markComplete(bookId, startedAt = 250L, finishedAt = 900L)
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    val request = singleQueuedRequest(db)
                    request.finished shouldBe true
                    request.startedAt shouldBe 250L
                    request.finishedAt shouldBe 900L
                } finally {
                    db.close()
                }
            }
        }

        test("marking finished without a picked start sends no start, though the row keeps its own") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo
                        .markComplete(bookId, startedAt = null, finishedAt = 900L)
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    singleQueuedRequest(db).startedAt shouldBe null
                    db
                        .playbackPositionDao()
                        .get(bookId)
                        .shouldNotBeNull()
                        .startedAt shouldBe 500L
                } finally {
                    db.close()
                }
            }
        }

        test("an ordinary position write never carries the locally-kept start") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(finishedEntity(bookId))

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.Position(positionMs = 5_000L, speed = 1.25f))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    singleQueuedRequest(db).startedAt shouldBe null
                } finally {
                    db.close()
                }
            }
        }

        // Position writes coalesce: a later write for the same book replaces the queued one. The
        // replacement is a fresh snapshot of the row, which carries the picked finish day (the row
        // keeps it) but not the picked start (the row's startedAt is never sent). A picked start must
        // still reach the server, so it is carried into the write that supersedes it.

        test("a picked start and finish survive a later write that supersedes the queued finish") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo.markComplete(bookId, startedAt = 250L, finishedAt = 900L)
                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.Speed(positionMs = 90_000L, speed = 1.5f, custom = true))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    val request = singleQueuedRequest(db)
                    request.playbackSpeed shouldBe 1.5f
                    request.finished shouldBe true
                    request.startedAt shouldBe 250L
                    request.finishedAt shouldBe 900L
                } finally {
                    db.close()
                }
            }
        }

        test("a picked start survives a later write that takes the place of a finish the server never took") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))
                    repo.markComplete(bookId, startedAt = 250L, finishedAt = 900L)
                    val dao = db.pendingOperationV2Dao()
                    dao.update(dao.nextDispatchable().single().copy(failureCount = MAX_RETRYABLE_ATTEMPTS + 1))

                    repo
                        .savePlaybackState(bookId, PlaybackUpdate.Speed(positionMs = 90_000L, speed = 1.5f, custom = true))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    val request = singleQueuedRequest(db)
                    request.finished shouldBe true
                    request.startedAt shouldBe 250L
                    dao.countDeadLetters() shouldBe 0
                } finally {
                    db.close()
                }
            }
        }

        test("a reset that supersedes a queued finish drops its picked start") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val repo = repoAgainst(db)
                    val bookId = BookId("b1")
                    db.playbackPositionDao().save(playedEntity(bookId))

                    repo.markComplete(bookId, startedAt = 250L, finishedAt = 900L)
                    repo.restartBook(bookId).shouldBeInstanceOf<AppResult.Success<*>>()

                    val request = singleQueuedRequest(db)
                    request.finished shouldBe false
                    request.startedAt shouldBe null
                } finally {
                    db.close()
                }
            }
        }
    })
