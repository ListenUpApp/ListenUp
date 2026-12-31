package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.SyncError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.EntityKind
import com.calypsan.listenup.client.data.local.db.EntityEntity
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer

// Queue is payload-agnostic (payload arrives pre-encoded); any serializer works.
// A synthetic channel whose name is deliberately NOT one of OutboxChannels.all — several tests below
// assert behaviour for an undeclared domain (e.g. OutcomeUnknown quarantine). Do not reuse a real
// channel name here (it used to be "tags", which is now a declared idempotent channel).
private val upsertOnlyChannel =
    OutboxChannel("undeclared_test_domain", String.serializer(), setOf(OpKind.Upsert), idempotent = true)

// A second synthetic channel (also not one of OutboxChannels.all) for tests that need both
// Update and Delete op kinds on the same entity.
private val updateDeleteChannel =
    OutboxChannel(
        "undeclared_update_delete_domain",
        String.serializer(),
        setOf(OpKind.Update, OpKind.Delete),
        idempotent = true,
    )

class PendingOperationQueueTest :
    FunSpec({

        test("enqueue stores an op with a non-blank clientOpId") {
            runTest {
                val db = createInMemoryTestDatabase()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { 1_000L },
                    )
                val opId =
                    queue.enqueue(
                        channel = upsertOnlyChannel,
                        entityId = "t1",
                        op = OpKind.Upsert,
                        payload = "{}",
                        ownerUserId = "u1",
                    )
                opId.isNotBlank() shouldBe true
                db.pendingOperationV2Dao().get(opId) shouldNotBe null
                db.close()
            }
        }

        test("enqueue rejects an op kind the channel does not declare") {
            runTest {
                val db = createInMemoryTestDatabase()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { 1_000L },
                    )
                shouldThrow<IllegalStateException> {
                    queue.enqueue(upsertOnlyChannel, "t1", OpKind.Create, "{}", "u1")
                }.message shouldContain upsertOnlyChannel.name
                db.close()
            }
        }

        test("enqueue stores the channel name and the op's wire string") {
            runTest {
                val db = createInMemoryTestDatabase()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { 1_000L },
                    )
                val opId = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                val row = db.pendingOperationV2Dao().get(opId)!!
                row.domainName shouldBe upsertOnlyChannel.name
                row.opType shouldBe "upsert"
                db.close()
            }
        }

        test("hasQueuedOpFor is true while a dispatchable op is queued for the entity") {
            runTest {
                val db = createInMemoryTestDatabase()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { 1_000L },
                    )
                queue.hasQueuedOpFor(upsertOnlyChannel.name, "t1") shouldBe false
                queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                queue.hasQueuedOpFor(upsertOnlyChannel.name, "t1") shouldBe true
                // A different entity on the same channel is not in flight.
                queue.hasQueuedOpFor(upsertOnlyChannel.name, "t2") shouldBe false
                db.close()
            }
        }

        test("hasQueuedOpFor is false once the op is dead-lettered — the shield lifts so the entity converges") {
            runTest {
                val db = createInMemoryTestDatabase()
                // A non-retryable failure dead-letters the op on the first drain. (A *thrown* transport
                // fault now retries instead of dead-lettering immediately — see the drain's throw-catch —
                // so it can no longer stand in for a terminal failure here.)
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Failure(SyncError.NotFound(domain = "tags", entityId = "t1")) },
                        nowMillis = { 1_000L },
                    )
                queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                queue.hasQueuedOpFor(upsertOnlyChannel.name, "t1") shouldBe true
                queue.drain() // non-retryable failure → op dead-lettered
                queue.hasQueuedOpFor(upsertOnlyChannel.name, "t1") shouldBe false
                db.close()
            }
        }

        test("drain dispatches one op per (domain, entityId) group at a time") {
            runTest {
                val db = createInMemoryTestDatabase()
                val sent = mutableListOf<String>()
                val sender =
                    PendingOperationSender { op ->
                        sent += op.clientOpId
                        AppResult.Success(Unit)
                    }
                var clock = 0L
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = sender,
                        nowMillis = { clock++ },
                    )
                val a = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                val b = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                val c = queue.enqueue(upsertOnlyChannel, "t2", OpKind.Upsert, "{}", "u1")
                queue.drain()
                // First wave: t1's earliest + t2's earliest.
                sent shouldContainExactly [a, c]
                queue.drain()
                // Second wave: t1's next op (b), now that a is gone.
                sent shouldContainExactly [a, c, b]
                db.close()
            }
        }

        test("drain reports remaining dispatchable ops in DrainOutcome") {
            runTest {
                val db = createInMemoryTestDatabase()
                var clock = 0L
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { clock++ },
                    )
                queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                queue.enqueue(upsertOnlyChannel, "t2", OpKind.Upsert, "{}", "u1")
                val first = queue.drain()
                first.sent shouldBe 2
                first.remainingDispatchable shouldBe 1
                val second = queue.drain()
                second.sent shouldBe 1
                second.remainingDispatchable shouldBe 0
                db.close()
            }
        }

        test("enqueue bumps enqueuedAt so two same-clock ops for one entity never tie") {
            runTest {
                val db = createInMemoryTestDatabase()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { 1_000L },
                    )
                val first = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                val second = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                val firstRow = db.pendingOperationV2Dao().get(first)!!
                val secondRow = db.pendingOperationV2Dao().get(second)!!
                (secondRow.enqueuedAt > firstRow.enqueuedAt) shouldBe true
                db.close()
            }
        }

        test("update then delete for the same entity at the same instant drains update first, delete second") {
            runTest {
                val db = createInMemoryTestDatabase()
                val sent = mutableListOf<String>()
                val sender =
                    PendingOperationSender { op ->
                        sent += op.opType
                        AppResult.Success(Unit)
                    }
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = sender,
                        nowMillis = { 1_000L },
                    )
                queue.enqueue(updateDeleteChannel, "t1", OpKind.Update, "{}", "u1")
                queue.enqueue(updateDeleteChannel, "t1", OpKind.Delete, "{}", "u1")
                queue.drain()
                sent shouldContainExactly ["update"]
                queue.drain()
                sent shouldContainExactly ["update", "delete"]
                db.close()
            }
        }

        test("enqueue with coalesce=true keeps only the latest queued op for the same (domain, entity, opType)") {
            runTest {
                val db = createInMemoryTestDatabase()
                var clock = 0L
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { clock++ },
                    )
                val stale =
                    queue.enqueue(OutboxChannels.Positions, "b1", OpKind.Upsert, """{"v":1}""", "u1", coalesce = true)
                val other =
                    queue.enqueue(OutboxChannels.Positions, "b2", OpKind.Upsert, """{"v":9}""", "u1", coalesce = true)
                val latest =
                    queue.enqueue(OutboxChannels.Positions, "b1", OpKind.Upsert, """{"v":2}""", "u1", coalesce = true)
                db.pendingOperationV2Dao().get(stale) shouldBe null
                db.pendingOperationV2Dao().get(other) shouldNotBe null
                db.pendingOperationV2Dao().get(latest)?.payload shouldBe """{"v":2}"""
                db.pendingOperationV2Dao().countDispatchable() shouldBe 2
                db.close()
            }
        }

        test("observeFailedOperations emits terminal ops with their lastError code") {
            runTest {
                val db = createInMemoryTestDatabase()
                val sender =
                    PendingOperationSender { op ->
                        if (op.entityId == "t1") {
                            AppResult.Failure(SyncError.NotFound(domain = "tags", entityId = "t1"))
                        } else {
                            AppResult.Success(Unit)
                        }
                    }
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = sender,
                        nowMillis = { 1_000L },
                    )
                queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                queue.drain()
                val healthy = queue.enqueue(upsertOnlyChannel, "t2", OpKind.Upsert, "{}", "u1")
                val failed = queue.observeFailedOperations().first()
                failed.map { it.entityId } shouldContainExactly ["t1"]
                failed.single().lastError shouldBe SyncError.NotFound(domain = "tags", entityId = "t1").code
                val pending = queue.observePendingOperations().first()
                pending.map { it.clientOpId } shouldContainExactly [healthy]
                db.close()
            }
        }

        test("retryOp makes a terminal op dispatchable again and ticks the enqueue signal") {
            runTest {
                val db = createInMemoryTestDatabase()
                var shouldFail = true
                val sender =
                    PendingOperationSender {
                        if (shouldFail) {
                            AppResult.Failure(SyncError.NotFound(domain = "tags", entityId = "t1"))
                        } else {
                            AppResult.Success(Unit)
                        }
                    }
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = sender,
                        nowMillis = { 1_000L },
                    )
                val opId = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                queue.drain()
                db.pendingOperationV2Dao().nextDispatchable().map { it.clientOpId } shouldBe []
                val signalBefore = queue.observeEnqueueSignal().value
                queue.retryOp(opId)
                queue.observeEnqueueSignal().value shouldBe signalBefore + 1
                db.pendingOperationV2Dao().nextDispatchable().map { it.clientOpId } shouldContainExactly [opId]
                shouldFail = false
                queue.drain()
                db.pendingOperationV2Dao().get(opId) shouldBe null
                db.close()
            }
        }

        test("dismissOp removes the op from the queue") {
            runTest {
                val db = createInMemoryTestDatabase()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { 1_000L },
                    )
                val opId = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")
                queue.dismissOp(opId)
                db.pendingOperationV2Dao().get(opId) shouldBe null
                val expectedDepth = 0
                queue.observeQueueDepth().first() shouldBe expectedDepth
                db.close()
            }
        }

        test("a coalescing enqueue drops a given-up op it takes the place of, and no other") {
            runTest {
                val db = createInMemoryTestDatabase()
                val dao = db.pendingOperationV2Dao()
                for ([opId, entityId] in ["same slot" to "b1", "other entity" to "b2"]) {
                    dao.insert(
                        PendingOperationV2Entity(
                            clientOpId = opId,
                            domainName = "playback_positions",
                            entityId = entityId,
                            opType = "upsert",
                            payload = "{}",
                            enqueuedAt = 1L,
                            lastAttemptAt = 2L,
                            failureCount = 6,
                            lastError = "SYNC_FAILED",
                            ownerUserId = "u1",
                        ),
                    )
                }
                val queue =
                    PendingOperationQueue(
                        dao = dao,
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { 1_000L },
                    )
                queue.enqueue(OutboxChannels.Positions, "b1", OpKind.Upsert, "{}", "u1", coalesce = true)
                dao.get("same slot") shouldBe null
                dao.get("other entity") shouldNotBe null
                db.close()
            }
        }

        test("drain GCs dead letters older than the retention window") {
            runTest {
                val db = createInMemoryTestDatabase()
                val dao = db.pendingOperationV2Dao()
                val now = 100L * 24 * 60 * 60 * 1000 // day 100
                val queue =
                    PendingOperationQueue(
                        dao = dao,
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { now },
                    )
                dao.insert(
                    deadLetterFixture(
                        "dead-ancient",
                        failureCount = MAX_RETRYABLE_ATTEMPTS + 1,
                        lastAttemptAt = now - 31L * 24 * 60 * 60 * 1000,
                    ),
                )
                dao.insert(
                    deadLetterFixture(
                        "dead-recent",
                        failureCount = MAX_RETRYABLE_ATTEMPTS + 1,
                        lastAttemptAt = now - 1L * 24 * 60 * 60 * 1000,
                    ),
                )

                queue.drain()

                dao.get("dead-ancient") shouldBe null
                dao.get("dead-recent") shouldNotBe null
                db.close()
            }
        }

        test("drain does not dispatch an op enqueued for a different owner than the active user") {
            runTest {
                val db = createInMemoryTestDatabase()
                val sent = mutableListOf<String>()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender =
                            PendingOperationSender { op ->
                                sent += op.clientOpId
                                AppResult.Success(Unit)
                            },
                        nowMillis = { 1_000L },
                    )
                // "B" is the active user (e.g. just signed in); the table is empty so the sweep
                // has nothing to remove.
                queue.clearForUserChange("B")
                // Simulate the orphan race: a just-signed-out user "A"'s in-flight
                // OfflineEditor.edit() commits its enqueue AFTER the sweep already ran.
                val orphan = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", ownerUserId = "A")

                val outcome = queue.drain()

                outcome.sent shouldBe 0
                sent shouldBe []
                db.pendingOperationV2Dao().get(orphan) shouldNotBe null
                db.close()
            }
        }

        test("a subsequent clearForUserChange sweeps an orphaned op the dispatch guard left behind") {
            runTest {
                val db = createInMemoryTestDatabase()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender = PendingOperationSender { AppResult.Success(Unit) },
                        nowMillis = { 1_000L },
                    )
                queue.clearForUserChange("B")
                val orphan = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", ownerUserId = "A")
                queue.drain() // blocked by the owner guard, not dispatched

                // The next sweep cycle for "B" (e.g. a reconnect) is the real cleanup —
                // the dispatch guard only prevented the wrong-session drain in between.
                queue.clearForUserChange("B")

                db.pendingOperationV2Dao().get(orphan) shouldBe null
                db.close()
            }
        }

        test("drain dispatches an op owned by the active user") {
            runTest {
                val db = createInMemoryTestDatabase()
                val sent = mutableListOf<String>()
                val queue =
                    PendingOperationQueue(
                        dao = db.pendingOperationV2Dao(),
                        sender =
                            PendingOperationSender { op ->
                                sent += op.clientOpId
                                AppResult.Success(Unit)
                            },
                        nowMillis = { 1_000L },
                    )
                queue.clearForUserChange("A")
                val opId = queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", ownerUserId = "A")

                val outcome = queue.drain()

                outcome.sent shouldBe 1
                sent shouldContainExactly [opId]
                db.close()
            }
        }

        test("concurrent drain() calls never dispatch the same op twice") {
            runBlocking {
                val db = createInMemoryTestDatabase()
                try {
                    val dispatchCount = AtomicInteger(0)
                    val firstSenderEntered = CompletableDeferred<Unit>()
                    val releaseFirstSender = CompletableDeferred<Unit>()
                    val sender =
                        PendingOperationSender {
                            // The FIRST dispatch parks mid-send (holding the op's row un-deleted) so a
                            // concurrent second drain() gets a real chance to read the same still-queued
                            // row before the first drain deletes it — the exact double-send window
                            // `PendingOperationQueue.drain` must close by construction.
                            if (dispatchCount.incrementAndGet() == 1) {
                                firstSenderEntered.complete(Unit)
                                releaseFirstSender.await()
                            }
                            AppResult.Success(Unit)
                        }
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                        )
                    queue.enqueue(upsertOnlyChannel, "t1", OpKind.Upsert, "{}", "u1")

                    val firstDrain = async { queue.drain() }
                    firstSenderEntered.await()
                    val secondDrain = async { queue.drain() }
                    // Give the second drain a real chance to race the first drain's still-unfinished
                    // dispatch before releasing it.
                    delay(50)
                    releaseFirstSender.complete(Unit)
                    firstDrain.await()
                    secondDrain.await()

                    dispatchCount.get() shouldBe 1
                } finally {
                    db.close()
                }
            }
        }

        test("a coalescing enqueue that fails on insert leaves the previously queued op intact") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val realDao = db.pendingOperationV2Dao()
                    val ok =
                        PendingOperationQueue(
                            dao = realDao,
                            sender = PendingOperationSender { AppResult.Success(Unit) },
                            transactionRunner = RoomTransactionRunner(db),
                        )
                    ok.enqueue(upsertOnlyChannel, "e1", OpKind.Upsert, """{"v":1}""", "u1", coalesce = true)
                    db.pendingOperationV2Dao().observePending().first() shouldHaveSize 1

                    val failing =
                        PendingOperationQueue(
                            dao = InsertFailingDao(realDao),
                            sender = PendingOperationSender { AppResult.Success(Unit) },
                            transactionRunner = RoomTransactionRunner(db),
                        )
                    shouldThrow<IllegalStateException> {
                        failing.enqueue(upsertOnlyChannel, "e1", OpKind.Upsert, """{"v":2}""", "u1", coalesce = true)
                    }

                    // The delete must have rolled back with the failed insert.
                    db.pendingOperationV2Dao().observePending().first() shouldHaveSize 1
                } finally {
                    db.close()
                }
            }
        }
        // ---- cancelUnsent: the queue-level contract an undo of a delete stands on ----

        test("cancelUnsent withdraws a never-attempted op, runs alongside, and reports Cancelled") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val queue = PendingOperationQueue(db.pendingOperationV2Dao(), sender = { AppResult.Success(Unit) })
                    queue.enqueue(updateDeleteChannel, "e1", OpKind.Delete, "{}", "u1")
                    var ranAlongside = false

                    queue.cancelUnsent(updateDeleteChannel, "e1", OpKind.Delete) { ranAlongside = true } shouldBe
                        UnsentCancel.Cancelled

                    ranAlongside shouldBe true
                    db.pendingOperationV2Dao().observePending().first() shouldHaveSize 0
                } finally {
                    db.close()
                }
            }
        }

        // A pre-send failure never reached the server, so the op is as unsent as one never attempted.
        [
            "NetworkUnavailable" to TransportError.NetworkUnavailable(),
            "Timeout" to TransportError.Timeout(),
            "AuthError" to AuthError.SessionExpired(),
        ].forEach { [name, error] ->
            test("cancelUnsent withdraws an op parked by a pre-send $name, which never reached the server") {
                runTest {
                    val db = createInMemoryTestDatabase()
                    try {
                        val queue = PendingOperationQueue(db.pendingOperationV2Dao(), sender = { AppResult.Failure(error) })
                        queue.enqueue(updateDeleteChannel, "e1", OpKind.Delete, "{}", "u1")
                        queue.drain().parkedFailures shouldBe 1

                        queue.cancelUnsent(updateDeleteChannel, "e1", OpKind.Delete) {} shouldBe UnsentCancel.Cancelled

                        db.pendingOperationV2Dao().observePending().first() shouldHaveSize 0
                    } finally {
                        db.close()
                    }
                }
            }
        }

        // Each of these handed the op to the server without a verdict that it didn't land. The real `entities`
        // channel, because it is idempotent: an OutcomeUnknown parks there rather than dead-lettering.
        [
            "an OutcomeUnknown park" to PendingOperationSender { AppResult.Failure(TransportError.OutcomeUnknown()) },
            "a server-answered 5xx burn" to
                PendingOperationSender { AppResult.Failure(TransportError.Server5xx(statusCode = 503)) },
            "a sender that throws" to PendingOperationSender { error("socket died mid-send") },
        ].forEach { [name, sender] ->
            test("cancelUnsent leaves an op alone after $name, since it may have landed") {
                runTest {
                    val db = createInMemoryTestDatabase()
                    try {
                        val queue = PendingOperationQueue(db.pendingOperationV2Dao(), sender = sender)
                        queue.enqueue(OutboxChannels.Entities, "e1", OpKind.Delete, "{}", "u1")
                        queue.drain()
                        var ranAlongside = false

                        queue.cancelUnsent(OutboxChannels.Entities, "e1", OpKind.Delete) { ranAlongside = true } shouldBe
                            UnsentCancel.Attempted

                        ranAlongside shouldBe false
                        db.pendingOperationV2Dao().observePending().first() shouldHaveSize 1
                    } finally {
                        db.close()
                    }
                }
            }
        }

        test("a later pre-send park does not launder an earlier may-have-landed attempt") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val replies =
                        ArrayDeque<AppResult<Unit>>(
                            [
                                AppResult.Failure(TransportError.OutcomeUnknown()),
                                AppResult.Failure(TransportError.NetworkUnavailable()),
                            ],
                        )
                    val queue = PendingOperationQueue(db.pendingOperationV2Dao(), sender = { replies.removeFirst() })
                    queue.enqueue(OutboxChannels.Entities, "e1", OpKind.Delete, "{}", "u1")
                    queue.drain()
                    queue.drain()

                    queue.cancelUnsent(OutboxChannels.Entities, "e1", OpKind.Delete) {} shouldBe UnsentCancel.Attempted
                } finally {
                    db.close()
                }
            }
        }

        test("cancelUnsent withdraws a dead letter the server refused, runs alongside, and reports DeadLettered") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val queue =
                        PendingOperationQueue(
                            db.pendingOperationV2Dao(),
                            sender = { AppResult.Failure(TransportError.Server4xx(statusCode = 400)) },
                        )
                    queue.enqueue(updateDeleteChannel, "e1", OpKind.Delete, "{}", "u1")
                    queue.drain().terminalFailures shouldBe 1
                    var ranAlongside = false

                    queue.cancelUnsent(updateDeleteChannel, "e1", OpKind.Delete) { ranAlongside = true } shouldBe
                        UnsentCancel.DeadLettered

                    ranAlongside shouldBe true
                    db.pendingOperationV2Dao().observeFailed().first() shouldHaveSize 0
                } finally {
                    db.close()
                }
            }
        }

        test("a dead letter that may have landed is Attempted, and stays for the failed-operations surface") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    // An undeclared channel is not idempotent, so a lost response dead-letters instead of parking.
                    val queue =
                        PendingOperationQueue(
                            db.pendingOperationV2Dao(),
                            sender = { AppResult.Failure(TransportError.OutcomeUnknown()) },
                        )
                    queue.enqueue(updateDeleteChannel, "e1", OpKind.Delete, "{}", "u1")
                    queue.drain().terminalFailures shouldBe 1

                    queue.cancelUnsent(updateDeleteChannel, "e1", OpKind.Delete) {} shouldBe UnsentCancel.Attempted

                    db.pendingOperationV2Dao().observeFailed().first() shouldHaveSize 1
                } finally {
                    db.close()
                }
            }
        }

        test("cancelUnsent waits for an in-flight send to resolve, then reports NotQueued") {
            runBlocking {
                val db = createInMemoryTestDatabase()
                try {
                    val senderEntered = CompletableDeferred<Unit>()
                    val releaseSend = CompletableDeferred<Unit>()
                    val queue =
                        PendingOperationQueue(
                            db.pendingOperationV2Dao(),
                            sender = {
                                senderEntered.complete(Unit)
                                releaseSend.await()
                                AppResult.Success(Unit)
                            },
                        )
                    queue.enqueue(updateDeleteChannel, "e1", OpKind.Delete, "{}", "u1")

                    val drain = async { queue.drain() }
                    senderEntered.await()
                    val cancel = async { queue.cancelUnsent(updateDeleteChannel, "e1", OpKind.Delete) {} }
                    // Without the drain lock, cancel would read the still-queued, never-attempted row right
                    // now and withdraw a Delete that is already on the wire.
                    delay(100)
                    cancel.isCompleted shouldBe false

                    releaseSend.complete(Unit)
                    drain.await().sent shouldBe 1
                    cancel.await() shouldBe UnsentCancel.NotQueued
                } finally {
                    db.close()
                }
            }
        }

        test("cancelUnsent rolls back when alongside throws: the op stays queued and the local row is unchanged") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val tombstone =
                        EntityEntity(
                            id = "e1",
                            kind = EntityKind.CHARACTER,
                            name = "Darrow",
                            deletedAt = 40,
                            createdAt = 1,
                            updatedAt = 40,
                        )
                    db.entityDao().upsert(tombstone)
                    val queue =
                        PendingOperationQueue(
                            db.pendingOperationV2Dao(),
                            sender = { AppResult.Success(Unit) },
                            transactionRunner = RoomTransactionRunner(db),
                        )
                    queue.enqueue(updateDeleteChannel, "e1", OpKind.Delete, "{}", "u1")

                    shouldThrow<IllegalStateException> {
                        queue.cancelUnsent(updateDeleteChannel, "e1", OpKind.Delete) {
                            db.entityDao().upsert(tombstone.copy(deletedAt = null))
                            error("restore boom")
                        }
                    }

                    db.pendingOperationV2Dao().observePending().first() shouldHaveSize 1
                    db.entityDao().findById("e1") shouldBe tombstone
                } finally {
                    db.close()
                }
            }
        }

        test("cancelUnsent touches only its own slot: other entities, op kinds and channels keep their rows") {
            runTest {
                val db = createInMemoryTestDatabase()
                try {
                    val queue = PendingOperationQueue(db.pendingOperationV2Dao(), sender = { AppResult.Success(Unit) })
                    queue.enqueue(updateDeleteChannel, "e1", OpKind.Delete, "{}", "u1")
                    val sameEntityUpdate = queue.enqueue(updateDeleteChannel, "e1", OpKind.Update, "{}", "u1")
                    val otherEntity = queue.enqueue(updateDeleteChannel, "e2", OpKind.Delete, "{}", "u1")
                    val otherChannel = queue.enqueue(upsertOnlyChannel, "e1", OpKind.Upsert, "{}", "u1")

                    queue.cancelUnsent(updateDeleteChannel, "e1", OpKind.Delete) {} shouldBe UnsentCancel.Cancelled

                    db
                        .pendingOperationV2Dao()
                        .observePending()
                        .first()
                        .map { it.clientOpId }
                        .toSet() shouldBe setOf(sameEntityUpdate, otherEntity, otherChannel)
                } finally {
                    db.close()
                }
            }
        }
    })

// Kotlin interface delegation forwards every other member to the real Room DAO, so the
// delete really happens against the database and only the insert blows up — which is the
// only way to observe whether the two are in one transaction.
private class InsertFailingDao(
    delegate: PendingOperationV2Dao,
) : PendingOperationV2Dao by delegate {
    override suspend fun insert(op: PendingOperationV2Entity): Unit = error("insert boom")
}

private fun deadLetterFixture(
    clientOpId: String,
    failureCount: Int = 0,
    enqueuedAt: Long = 1_000L,
    lastAttemptAt: Long? = null,
) = PendingOperationV2Entity(
    clientOpId = clientOpId,
    domainName = "books",
    entityId = "e-$clientOpId",
    opType = "update",
    payload = "{}",
    enqueuedAt = enqueuedAt,
    lastAttemptAt = lastAttemptAt,
    failureCount = failureCount,
    lastError = null,
    ownerUserId = "u1",
)
