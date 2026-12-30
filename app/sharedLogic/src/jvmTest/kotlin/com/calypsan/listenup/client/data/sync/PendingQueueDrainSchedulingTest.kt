package com.calypsan.listenup.client.data.sync

import kotlinx.coroutines.flow.emptyFlow
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.sync.SyncFrame
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.sync.Tag
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.shouldBe
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.serializer

// "tags" is not a real outbox channel — a minimal local fixture for a hypothetical
// un-mirrored domain, matching the queue's payload-agnostic contract.
private val tagsChannel = OutboxChannel("tags", String.serializer(), setOf(OpKind.Upsert), idempotent = true)

private const val TIMEOUT_SECONDS = 5L
private const val RETRY_TIMEOUT_SECONDS = 10L
private const val MIN_RETRY_ATTEMPTS = 2
private const val POLL_DELAY_MILLIS = 20L

/**
 * Proves a negative — [current] stays at [expected] for the whole [windowMillis] window — by
 * polling every [POLL_DELAY_MILLIS] and failing IMMEDIATELY the instant a deviation is observed,
 * rather than a single point-in-time read after a fixed sleep. A fixed-sleep-then-single-read is
 * inherently load-sensitive: it only catches a deviation that happens to still hold at the exact
 * moment the assertion runs, and gives no information about when the deviation actually happened.
 * Passes once the full window elapses without any deviation.
 */
private suspend fun assertStaysAt(
    expected: Int,
    windowMillis: Long = POLL_DELAY_MILLIS * 10,
    current: () -> Int,
) {
    val deadline = TimeSource.Monotonic.markNow() + windowMillis.milliseconds
    while (deadline.hasNotPassedNow()) {
        val observed = current()
        if (observed != expected) {
            throw AssertionError(
                "expected to stay at $expected for ${windowMillis}ms but observed $observed mid-window",
            )
        }
        delay(POLL_DELAY_MILLIS)
    }
}

/**
 * Verifies `SyncEngine` schedules `PendingOperationQueue.drain()` on the three
 * triggers the queue's KDoc promises:
 *
 *  1. Connection state transitions to [ConnectionState.Connected].
 *  2. A new op is enqueued while the engine is already connected.
 *  3. After a drain that produced retryable failures, the engine drains again
 *     once the first of them is due, so transient failures don't strand the op.
 *
 * Pre-fix: `drain()` existed but the engine never scheduled it. Local-first
 * writes scaffolded by the Renovation could never reach the server.
 */
class PendingQueueDrainSchedulingTest :
    FunSpec({

        test("drain is scheduled when connection transitions to Connected") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    // replay = 64 so a late `sent.first { ... }` after the drain
                    // emit still sees the value; without replay, the emit could
                    // happen before the test's first() subscribes and be lost.
                    val sent = MutableSharedFlow<String>(replay = 64)
                    val sender =
                        PendingOperationSender { op ->
                            sent.tryEmit(op.clientOpId)
                            AppResult.Success(Unit)
                        }
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                        )
                    val state = SyncEngineState()
                    val sse = FakeSyncStreamClient(state)
                    val engine = buildEngine(db, queue, state, sse, scope)

                    // Op already enqueued before engine.start — so the only thing
                    // that can drain it is the connection-up trigger.
                    val opId = queue.enqueue(tagsChannel, "t1", OpKind.Upsert, "{}", "u1")

                    engine.start(currentUserId = "u1")

                    withTimeout(TIMEOUT_SECONDS.seconds) {
                        sent.first { it == opId }
                    }
                } finally {
                    // Order matters: cancel-and-join the scope BEFORE closing
                    // the DB. Closing the DB while a runDrain is mid-transaction
                    // crashes the native SQLite driver (SIGSEGV inside
                    // sqlite3Close).
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("drain is scheduled when an op is enqueued while already connected") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    // replay = 64 so a late `sent.first { ... }` after the drain
                    // emit still sees the value; without replay, the emit could
                    // happen before the test's first() subscribes and be lost.
                    val sent = MutableSharedFlow<String>(replay = 64)
                    val sender =
                        PendingOperationSender { op ->
                            sent.tryEmit(op.clientOpId)
                            AppResult.Success(Unit)
                        }
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                        )
                    val state = SyncEngineState()
                    val sse = FakeSyncStreamClient(state)
                    val engine = buildEngine(db, queue, state, sse, scope)

                    engine.start(currentUserId = "u1")

                    // Wait until the engine is observably Connected before enqueuing,
                    // so the assertion is "enqueue-while-connected triggers drain"
                    // and not "connection-up trigger happens to fire."
                    withTimeout(TIMEOUT_SECONDS.seconds) {
                        state.observe().first { it.connection is ConnectionState.Connected }
                    }

                    val opId = queue.enqueue(tagsChannel, "t-late", OpKind.Upsert, "{}", "u1")

                    withTimeout(TIMEOUT_SECONDS.seconds) {
                        sent.first { it == opId }
                    }
                } finally {
                    // Order matters: cancel-and-join the scope BEFORE closing
                    // the DB. Closing the DB while a runDrain is mid-transaction
                    // crashes the native SQLite driver (SIGSEGV inside
                    // sqlite3Close).
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("drain fires once per Connected transition, not per Connected re-emission with different lastEventId") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    // Wrap the DAO so we can count `nextDispatchable()` calls —
                    // each call corresponds 1:1 with a `runDrain()` wave inside
                    // the engine. Counting sends doesn't distinguish the bug
                    // (re-emissions only walk an empty queue and produce zero
                    // sends), so we count drain waves directly.
                    val dispatchCalls = AtomicInteger(0)
                    val dao = CountingDao(db.pendingOperationV2Dao(), dispatchCalls)
                    val sender = PendingOperationSender { AppResult.Success(Unit) }
                    val queue = PendingOperationQueue(dao = dao, sender = sender)
                    val state = SyncEngineState()
                    val sse = FakeSyncStreamClient(state)
                    val engine = buildEngine(db, queue, state, sse, scope)

                    engine.start(currentUserId = "u1")

                    // Wait until the engine is observably Connected and the
                    // first connection-up drain wave has executed. After this,
                    // dispatchCalls == 1.
                    withTimeout(TIMEOUT_SECONDS.seconds) {
                        state.observe().first { it.connection is ConnectionState.Connected }
                        while (dispatchCalls.get() < 1) {
                            delay(POLL_DELAY_MILLIS)
                        }
                    }
                    val baseline = dispatchCalls.get()

                    // Emit two more `Connected(lastEventId=X)` snapshots with
                    // different lastEventId values — simulating SSE frame arrivals
                    // that bump the cursor. Data-class equality treats these as
                    // distinct from the previous `Connected`, so a naive
                    // distinctUntilChanged on the raw connection lets them
                    // through and the engine schedules a drain per frame —
                    // a DB query per SSE frame on a busy firehose.
                    state.setConnection(ConnectionState.Connected(lastEventId = 1L))
                    state.setConnection(ConnectionState.Connected(lastEventId = 2L))

                    // The two re-emissions must NOT trigger additional drain
                    // waves: the trigger fires once per transition into
                    // Connected, not per Connected snapshot.
                    assertStaysAt(expected = baseline) { dispatchCalls.get() }
                } finally {
                    // Order matters: cancel-and-join the scope BEFORE closing
                    // the DB. Closing the DB while a runDrain is mid-transaction
                    // crashes the native SQLite driver (SIGSEGV inside
                    // sqlite3Close).
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("drain is rescheduled after retry backoff when a server-answered retryable send fails (Server5xx)") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    val serverErrorStatus = 503
                    val attempts = AtomicInteger(0)
                    val attemptIds = mutableListOf<String>()
                    val attemptsMutex = kotlinx.coroutines.sync.Mutex()
                    val sender =
                        PendingOperationSender { op ->
                            val n = attempts.incrementAndGet()
                            attemptsMutex.lock()
                            try {
                                attemptIds += op.clientOpId
                            } finally {
                                attemptsMutex.unlock()
                            }
                            if (n == 1) {
                                // Server ANSWERED with a transient 5xx — this earns the engine's backoff timer.
                                AppResult.Failure(TransportError.Server5xx(statusCode = serverErrorStatus))
                            } else {
                                AppResult.Success(Unit)
                            }
                        }
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                            // A short wait so the test doesn't have to wait long.
                            retrySchedule = RetrySchedule([50.milliseconds]),
                        )
                    val state = SyncEngineState()
                    val sse = FakeSyncStreamClient(state)
                    val engine = buildEngine(db, queue, state, sse, scope)

                    val opId = queue.enqueue(tagsChannel, "t-retry", OpKind.Upsert, "{}", "u1")

                    engine.start(currentUserId = "u1")

                    withTimeout(RETRY_TIMEOUT_SECONDS.seconds) {
                        while (attempts.get() < MIN_RETRY_ATTEMPTS) {
                            delay(POLL_DELAY_MILLIS)
                        }
                    }
                    attempts.get() shouldBeGreaterThanOrEqualTo MIN_RETRY_ATTEMPTS
                    attemptIds shouldContain opId
                    // The op was successfully sent on the retry, so the row is gone.
                    db.pendingOperationV2Dao().get(opId) shouldBe null
                } finally {
                    // Order matters: cancel-and-join the scope BEFORE closing
                    // the DB. Closing the DB while a runDrain is mid-transaction
                    // crashes the native SQLite driver (SIGSEGV inside
                    // sqlite3Close).
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("books waiting on a failing create don't make the engine retry it ahead of its backoff") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    val creates = AtomicInteger(0)
                    val sender =
                        PendingOperationSender { op ->
                            if (op.domainName == OutboxChannels.ReadingOrders.name) {
                                creates.incrementAndGet()
                                AppResult.Failure(TransportError.Server5xx(statusCode = 503))
                            } else {
                                AppResult.Success(Unit)
                            }
                        }
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                            retrySchedule = RetrySchedule([60.seconds]),
                        )
                    val state = SyncEngineState()
                    val engine = buildEngine(db, queue, state, FakeSyncStreamClient(state), scope)
                    // The tag op succeeds, so the wave makes progress; the books are all that is left beside the create.
                    queue.enqueue(tagsChannel, "t1", OpKind.Upsert, "{}", "u1")
                    queue.enqueueReadingOrder("ro")
                    queue.enqueueEntry("e1", OpKind.Create, ReadingOrderBookMutation.Add("e1", "ro", "b1"))
                    // A second op behind a held one is waiting just the same.
                    queue.enqueueEntry("e1", OpKind.Delete, ReadingOrderBookMutation.Remove("e1", "ro"))
                    queue.enqueueEntry("e2", OpKind.Create, ReadingOrderBookMutation.Add("e2", "ro", "b1"))

                    engine.start(currentUserId = "u1")
                    withTimeout(TIMEOUT_SECONDS.seconds) {
                        while (creates.get() < 1) delay(POLL_DELAY_MILLIS)
                    }

                    assertStaysAt(expected = 1) { creates.get() }
                } finally {
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("a book queued under an earlier clock than its order still goes out without another trigger") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    val sent = MutableSharedFlow<String>(replay = 64)
                    val clock = AtomicLong(2_000)
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = { op ->
                                sent.tryEmit(op.entityId)
                                AppResult.Success(Unit)
                            },
                            nowMillis = clock::get,
                        )
                    val state = SyncEngineState()
                    val engine = buildEngine(db, queue, state, FakeSyncStreamClient(state), scope)
                    queue.enqueueReadingOrder("ro")
                    clock.set(1_000)
                    queue.enqueueEntry("e1", OpKind.Create, ReadingOrderBookMutation.Add("e1", "ro", "b1"))

                    engine.start(currentUserId = "u1")

                    withTimeout(TIMEOUT_SECONDS.seconds) { sent.first { it == "e1" } }
                    sent.replayCache shouldBe ["ro", "e1"]
                } finally {
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("an unreachable-failure wave parks (no fixed-1s busy-loop); a Connected edge re-drives and delivers") {
            runBlocking {
                // One dedicated engine thread, so "the drain observer has seen this connection value"
                // is a deterministic wait (see settleEngine) rather than a wall-clock gap.
                val engineThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
                val scope = CoroutineScope(SupervisorJob() + engineThread)

                /**
                 * Returns once every task already queued on the engine thread has run. A `StateFlow`
                 * write resumes the engine's suspended observers by dispatching onto that thread there
                 * and then, so this guarantees the drain observer has processed the new value.
                 */
                suspend fun settleEngine() = withContext(engineThread) {}

                val db = createInMemoryTestDatabase()
                try {
                    val reachable =
                        java.util.concurrent.atomic
                            .AtomicBoolean(false)
                    val attempts = AtomicInteger(0)
                    val sender =
                        PendingOperationSender { _ ->
                            attempts.incrementAndGet()
                            if (reachable.get()) {
                                AppResult.Success(Unit)
                            } else {
                                // Server briefly unreachable (e.g. a restart): no verdict → park, never burn budget.
                                AppResult.Failure(TransportError.NetworkUnavailable())
                            }
                        }
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                            // A tiny wait so that IF the engine wrongly scheduled a timer retry, attempts would
                            // climb fast within the observation window — making the "parked, not looped" assertion sharp.
                            retrySchedule = RetrySchedule([20.milliseconds]),
                        )
                    val state = SyncEngineState()
                    val sse = FakeSyncStreamClient(state)
                    val engine = buildEngine(db, queue, state, sse, scope)

                    // Enqueued before start, so only the connection-up trigger drains it (one wave).
                    val opId = queue.enqueue(tagsChannel, "t-park", OpKind.Upsert, "{}", "u1")
                    engine.start(currentUserId = "u1")

                    // The connection-up wave attempts once and parks.
                    withTimeout(TIMEOUT_SECONDS.seconds) {
                        while (attempts.get() < 1) delay(POLL_DELAY_MILLIS)
                    }
                    // Parked: no busy-loop. Across many backoff windows the count must NOT climb.
                    assertStaysAt(expected = 1) { attempts.get() }
                    db.pendingOperationV2Dao().get(opId)?.failureCount shouldBe 0

                    // Server returns; a reconnect (Disconnected→Connected edge) re-drives drain and delivers.
                    // The settle between the two transitions makes the collector observe the intermediate
                    // Disconnected value — StateFlow conflates back-to-back emissions, so without it the
                    // collector can see Connected → Connected and the edge never fires.
                    reachable.set(true)
                    state.setConnection(ConnectionState.Disconnected(reason = "server restart"))
                    settleEngine()
                    state.setConnection(ConnectionState.Connected(lastEventId = null))
                    withTimeout(TIMEOUT_SECONDS.seconds) {
                        while (db.pendingOperationV2Dao().get(opId) != null) delay(POLL_DELAY_MILLIS)
                    }
                    db.pendingOperationV2Dao().get(opId) shouldBe null
                } finally {
                    db.closeAfterCancelling(scope)
                    engineThread.close()
                }
            }
        }

        test("an op enqueued while the SSE firehose is DOWN still drains when the device is online") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    val sent = MutableSharedFlow<String>(replay = 64)
                    val sender =
                        PendingOperationSender { op ->
                            sent.tryEmit(op.clientOpId)
                            AppResult.Success(Unit)
                        }
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                        )
                    val state = SyncEngineState()
                    // Firehose never connects; the outbox rides the RPC/request transport, which is up.
                    val sse = NeverConnectingSyncStreamClient(state)
                    val engine =
                        buildEngine(db, queue, state, sse, scope, networkMonitor = FakeNetworkMonitor(online = true))

                    engine.start(currentUserId = "u1")

                    // The firehose is observably NOT connected — proving the drain is not riding an SSE
                    // Connected edge. Playback progress etc. must still push over RPC.
                    (state.value.connection is ConnectionState.Connected) shouldBe false

                    val opId = queue.enqueue(tagsChannel, "t-offline-sse", OpKind.Upsert, "{}", "u1")

                    withTimeout(TIMEOUT_SECONDS.seconds) {
                        sent.first { it == opId }
                    }
                    db.pendingOperationV2Dao().get(opId) shouldBe null
                } finally {
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("an op enqueued while the device is OFFLINE does not drain (retry budget preserved)") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    val attempts = AtomicInteger(0)
                    val sender =
                        PendingOperationSender { _ ->
                            attempts.incrementAndGet()
                            AppResult.Failure(TransportError.NetworkUnavailable())
                        }
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                        )
                    val state = SyncEngineState()
                    val sse = NeverConnectingSyncStreamClient(state)
                    // Device offline: draining now would only burn the op's retry budget against an
                    // unreachable server — the outbox must hold until connectivity returns.
                    val engine =
                        buildEngine(db, queue, state, sse, scope, networkMonitor = FakeNetworkMonitor(online = false))

                    engine.start(currentUserId = "u1")

                    val opId = queue.enqueue(tagsChannel, "t-offline", OpKind.Upsert, "{}", "u1")

                    // The engine must never attempt a drain while offline.
                    assertStaysAt(expected = 0) { attempts.get() }
                    // The op is still queued, its retry budget untouched, ready for the next online edge.
                    db.pendingOperationV2Dao().get(opId)?.failureCount shouldBe 0
                } finally {
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("a multi-op backlog for one entity fully drains after a single Connected transition") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    val sent = MutableSharedFlow<String>(replay = 64)
                    val sender =
                        PendingOperationSender { op ->
                            sent.tryEmit(op.clientOpId)
                            AppResult.Success(Unit)
                        }
                    val clock = AtomicLong(0)
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = sender,
                            nowMillis = { clock.incrementAndGet() },
                        )
                    val state = SyncEngineState()
                    val sse = FakeSyncStreamClient(state)
                    val engine = buildEngine(db, queue, state, sse, scope)
                    val a = queue.enqueue(tagsChannel, "t1", OpKind.Upsert, "{}", "u1")
                    val b = queue.enqueue(tagsChannel, "t1", OpKind.Upsert, "{}", "u1")
                    val c = queue.enqueue(tagsChannel, "t1", OpKind.Upsert, "{}", "u1")
                    engine.start(currentUserId = "u1")
                    withTimeout(TIMEOUT_SECONDS.seconds) { sent.first { it == c } }
                    db.pendingOperationV2Dao().get(a) shouldBe null
                    db.pendingOperationV2Dao().get(b) shouldBe null
                    db.pendingOperationV2Dao().get(c) shouldBe null
                } finally {
                    db.closeAfterCancelling(scope)
                }
            }
        }
    })

private suspend fun PendingOperationQueue.enqueueReadingOrder(id: String) {
    val create = ReadingOrderMutation.Create("cosmere", "Mine")
    val payload = contractJson.encodeToString(ReadingOrderMutation.serializer(), create)
    val _ = enqueue(OutboxChannels.ReadingOrders, id, OpKind.Create, payload, "u1")
}

private suspend fun PendingOperationQueue.enqueueEntry(
    key: String,
    op: OpKind,
    mutation: ReadingOrderBookMutation,
) {
    val payload = contractJson.encodeToString(ReadingOrderBookMutation.serializer(), mutation)
    val _ = enqueue(OutboxChannels.ReadingOrderBooks, key, op, payload, "u1")
}

private fun buildEngine(
    db: com.calypsan.listenup.client.data.local.db.ListenUpDatabase,
    queue: PendingOperationQueue,
    state: SyncEngineState,
    sse: SyncStreamClient,
    scope: CoroutineScope,
    networkMonitor: com.calypsan.listenup.client.domain.repository.NetworkMonitor = FakeNetworkMonitor(online = true),
): SyncEngine {
    val registry = ClientSyncDomainRegistry()
    registry.register(NoopTagHandler)
    val store = SyncCursorStore(db.syncCursorDao())
    val dispatcher =
        SyncEventDispatcher(
            registry = registry,
            state = state,
            cursorAdvance = liveFrameCursorAdvance(store),
        )
    return SyncEngine(
        serverAnswers = emptyFlow(),
        registry = registry,
        queue = queue,
        state = state,
        store = store,
        catchUp = NoopCatchUp,
        syncStreamClient = sse,
        reconciler = noopSyncReconciler(registry, store, NoopCatchUp),
        dispatcher = dispatcher,
        presenceRefreshSignal = PresenceRefreshSignal(),
        scope = scope,
        networkMonitor = networkMonitor,
    )
}

/** [NetworkMonitor] whose online state is fixed for the lifetime of a test. */
private class FakeNetworkMonitor(
    private val online: Boolean,
) : com.calypsan.listenup.client.domain.repository.NetworkMonitor {
    override fun isOnline(): Boolean = online

    override val onlineFlow = kotlinx.coroutines.flow.MutableStateFlow(online)

    override val onUnmeteredNetworkFlow = kotlinx.coroutines.flow.MutableStateFlow(online)
    override val onLocalNetworkFlow = kotlinx.coroutines.flow.MutableStateFlow(online)
}

/**
 * Stream client that NEVER reaches [ConnectionState.Connected] — `connect()` leaves the firehose
 * Disconnected. Models the outage the fix targets: the firehose is down, but the RPC/request
 * transport the outbox rides is healthy.
 */
private class NeverConnectingSyncStreamClient(
    private val state: SyncEngineState,
) : SyncStreamClient {
    private val flow = MutableSharedFlow<SyncFrame>()
    override val frames: SharedFlow<SyncFrame> = flow.asSharedFlow()

    override fun seedLastEventId(initial: Long?) = Unit

    override fun connect() {
        state.setConnection(ConnectionState.Disconnected(reason = "firehose down"))
    }

    override fun disconnect() {
        state.setConnection(ConnectionState.Disconnected(reason = "firehose down"))
    }

    override fun currentLastEventId(): Long? = null

    override suspend fun reseed(newLastEventId: Long?) = Unit

    override fun reconnectNow() = Unit
}

private object NoopCatchUp : CatchUp {
    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}

private object NoopTagHandler : SyncDomainHandler<Tag> {
    override val domainName = "tags"
    override val payloadSerializer = Tag.serializer()

    override fun syncId(item: Tag): String = item.id

    override suspend fun onEvent(event: com.calypsan.listenup.api.sync.SyncEvent<Tag>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun onCatchUpItem(
        item: Tag,
        isTombstone: Boolean,
    ): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>> = []
}

/**
 * DAO decorator that counts calls to [nextDispatchable] so a test can assert
 * how many drain waves the engine fired — each `runDrain()` invocation calls
 * `nextDispatchable()` exactly once.
 */
private class CountingDao(
    private val delegate: com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao,
    private val dispatchCalls: AtomicInteger,
) : com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao {
    override suspend fun insert(op: com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity) = delegate.insert(op)

    override suspend fun get(clientOpId: String) = delegate.get(clientOpId)

    override suspend fun delete(clientOpId: String) = delegate.delete(clientOpId)

    override suspend fun requestHeal(heal: com.calypsan.listenup.client.data.local.db.PendingHealEntity) = delegate.requestHeal(heal)

    override suspend fun pendingHeals() = delegate.pendingHeals()

    override suspend fun owesHeal(
        domainName: String,
        entityId: String,
    ) = delegate.owesHeal(domainName, entityId)

    override suspend fun settleHeal(
        domainName: String,
        entityId: String,
        requestId: String,
    ) = delegate.settleHeal(domainName, entityId, requestId)

    override suspend fun deleteAllHeals() = delegate.deleteAllHeals()

    override suspend fun update(op: com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity) = delegate.update(op)

    override suspend fun nextDispatchable(
        ownerUserId: String?,
        maxAttempts: Int,
    ): List<com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity> {
        dispatchCalls.incrementAndGet()
        return delegate.nextDispatchable(ownerUserId, maxAttempts)
    }

    override suspend fun countDispatchable(
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.countDispatchable(ownerUserId, maxAttempts)

    override suspend fun hasQueuedOpInDomain(
        domainName: String,
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.hasQueuedOpInDomain(domainName, ownerUserId, maxAttempts)

    override suspend fun hasQueuedOp(
        domainName: String,
        entityId: String,
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.hasQueuedOp(domainName, entityId, ownerUserId, maxAttempts)

    override suspend fun opsInSlot(
        domainName: String,
        entityId: String,
        opType: String,
    ) = delegate.opsInSlot(domainName, entityId, opType)

    override suspend fun queuedOpsIn(
        domainName: String,
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.queuedOpsIn(domainName, ownerUserId, maxAttempts)

    override suspend fun queuedPayloadsBefore(
        domainName: String,
        opType: String,
        before: Long,
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.queuedPayloadsBefore(domainName, opType, before, ownerUserId, maxAttempts)

    override suspend fun deleteQueuedOps(
        domainName: String,
        entityId: String,
        opType: String,
        maxAttempts: Int,
    ) = delegate.deleteQueuedOps(domainName, entityId, opType, maxAttempts)

    override suspend fun latestQueuedPayload(
        domainName: String,
        entityId: String,
        opType: String,
        maxAttempts: Int,
    ) = delegate.latestQueuedPayload(domainName, entityId, opType, maxAttempts)

    override fun observePending(
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.observePending(ownerUserId, maxAttempts)

    override fun observeFailed(
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.observeFailed(ownerUserId, maxAttempts)

    override suspend fun resetFailureCount(clientOpId: String) = delegate.resetFailureCount(clientOpId)

    override suspend fun rearmSetAsideWith(createOpId: String) = delegate.rearmSetAsideWith(createOpId)

    override suspend fun deleteSetAsideWith(createOpId: String) = delegate.deleteSetAsideWith(createOpId)

    override fun observeQueueDepth(
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.observeQueueDepth(ownerUserId, maxAttempts)

    override fun observeDeadLetterCount(
        ownerUserId: String?,
        maxAttempts: Int,
    ) = delegate.observeDeadLetterCount(ownerUserId, maxAttempts)

    override suspend fun countDeadLetters(maxAttempts: Int) = delegate.countDeadLetters(maxAttempts)

    override suspend fun deleteAllExcept(keepUserId: String) = delegate.deleteAllExcept(keepUserId)

    override suspend fun deleteAll() = delegate.deleteAll()

    override suspend fun maxEnqueuedAtIn(domainName: String) = delegate.maxEnqueuedAtIn(domainName)

    override suspend fun maxEnqueuedAtFor(
        domainName: String,
        entityId: String,
    ) = delegate.maxEnqueuedAtFor(domainName, entityId)

    override suspend fun expiredDeadLetters(
        cutoffMillis: Long,
        maxAttempts: Int,
    ) = delegate.expiredDeadLetters(cutoffMillis, maxAttempts)

    override suspend fun gcDeadLetters(
        cutoffMillis: Long,
        maxAttempts: Int,
    ) = delegate.gcDeadLetters(cutoffMillis, maxAttempts)
}

/**
 * Fake stream client that mirrors production's `RpcSyncStreamClient.connect()` semantics:
 * `connect()` transitions [state] to [ConnectionState.Connected], which is what
 * the engine's connection-up trigger listens for.
 */
private class FakeSyncStreamClient(
    private val state: SyncEngineState,
) : SyncStreamClient {
    private val flow = MutableSharedFlow<SyncFrame>()
    override val frames: SharedFlow<SyncFrame> = flow.asSharedFlow()

    private var seeded: Long? = null

    override fun seedLastEventId(initial: Long?) {
        seeded = initial
    }

    override fun connect() {
        state.setConnection(ConnectionState.Connected(lastEventId = seeded))
    }

    override fun disconnect() {
        state.setConnection(ConnectionState.Disconnected(reason = "test"))
    }

    override fun currentLastEventId(): Long? = seeded

    override suspend fun reseed(newLastEventId: Long?) {
        disconnect()
        seeded = newLastEventId
    }

    override fun reconnectNow() = Unit
}
