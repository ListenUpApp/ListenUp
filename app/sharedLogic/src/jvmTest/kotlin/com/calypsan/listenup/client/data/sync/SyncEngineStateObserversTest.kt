package com.calypsan.listenup.client.data.sync

import kotlinx.coroutines.flow.emptyFlow
import com.calypsan.listenup.api.sync.SyncFrame
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.serializer

// Generous budget for reactive assertions that ride Room's InvalidationTracker-backed Flows,
// whose propagation latency spikes under full-suite CI load.
private const val OBSERVER_TIMEOUT_SECONDS = 15L
private const val POLL_INTERVAL_MILLIS = 20L

// "tags" is not a real outbox channel — a minimal local fixture for a hypothetical
// un-mirrored domain, matching the queue's payload-agnostic contract.
private val tagsChannel = OutboxChannel("tags", String.serializer(), setOf(OpKind.Upsert), idempotent = true)

/**
 * Verifies `SyncEngine` forwards `PendingOperationQueue.observeQueueDepth()` and
 * `observeDeadLetterCount()` into [SyncEngineState] so the diagnostics surface
 * reflects reality. Pre-fix: `setQueueDepth`/`setDeadLetterCount` were dead writers
 * — nothing ever invoked them, so `pendingQueueDepth` / `deadLetterCount`
 * were stuck at 0 forever.
 */
class SyncEngineStateObserversTest :
    FunSpec({

        test("SyncEngineState.pendingQueueDepth reflects PendingOperationQueue.observeQueueDepth") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    // Retryable failure keeps ops in the queue (failureCount increments but
                    // stays within budget, so the op remains dispatchable). Using a Success
                    // sender would drain-and-delete the op the moment the engine sees the
                    // enqueue signal, racing the assertion; a non-retryable failure would
                    // flip the op to a dead letter, which observeQueueDepth now excludes.
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender =
                                PendingOperationSender {
                                    AppResult.Failure(
                                        com.calypsan.listenup.api.error.TransportError
                                            .NetworkUnavailable(),
                                    )
                                },
                        )
                    val state = SyncEngineState()
                    val sse = FakeStateSyncStreamClient(state)
                    val engine = buildEngine(db, queue, state, sse, scope)

                    engine.start(currentUserId = "u1")

                    state.value.pendingQueueDepth shouldBe 0

                    queue.enqueue(tagsChannel, "t1", OpKind.Upsert, "{}", "u1")
                    queue.enqueue(tagsChannel, "t2", OpKind.Upsert, "{}", "u1")

                    val expectedDepth = 2
                    withTimeout(OBSERVER_TIMEOUT_SECONDS.seconds) {
                        state.observe().first { it.pendingQueueDepth == expectedDepth }
                    }
                } finally {
                    db.closeAfterCancelling(scope)
                }
            }
        }

        test("SyncEngineState.deadLetterCount reflects PendingOperationQueue.observeDeadLetterCount") {
            runBlocking {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val db = createInMemoryTestDatabase()
                try {
                    val queue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = PendingOperationSender { AppResult.Success(Unit) },
                        )
                    val state = SyncEngineState()
                    val sse = FakeStateSyncStreamClient(state)
                    val engine = buildEngine(db, queue, state, sse, scope)

                    engine.start(currentUserId = "u1")

                    // Insert a row directly via the DAO with failureCount already
                    // past the retry budget — bypassing PendingOperationQueue.enqueue
                    // (which would race the drain trigger and delete the op on the
                    // success path before we could mutate it). The DAO row is the
                    // invariant the failure-count flow watches, so writing to it
                    // directly is the canonical way to assert the observer wire-up.
                    val pastMax = 99
                    // Tried just now: the engine's first drain deletes dead letters older than the retention.
                    val triedAt = currentEpochMilliseconds()
                    db
                        .pendingOperationV2Dao()
                        .insert(
                            com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity(
                                clientOpId = "failed-op",
                                domainName = "tags",
                                entityId = "t1",
                                opType = "upsert",
                                payload = "{}",
                                enqueuedAt = triedAt,
                                lastAttemptAt = triedAt,
                                failureCount = pastMax,
                                lastError = "test",
                                ownerUserId = "u1",
                            ),
                        )

                    // Confirm the insert landed BEFORE asserting on the engine's observer pipeline,
                    // using a one-shot suspend read (countDeadLetters) rather than the reactive
                    // observeDeadLetterCount() Flow. A direct SELECT sees the committed row at once;
                    // collecting the Flow would instead wait on Room's InvalidationTracker, whose
                    // propagation latency is load-sensitive and unrelated to whether the write landed —
                    // the original source of this test's flakiness under full-suite CI load.
                    withTimeout(OBSERVER_TIMEOUT_SECONDS.seconds) {
                        while (db.pendingOperationV2Dao().countDeadLetters() != 1) {
                            delay(POLL_INTERVAL_MILLIS)
                        }
                    }

                    // Now the genuinely reactive assertion: SyncEngineState forwards the DAO's
                    // dead-letter count. This one legitimately rides the InvalidationTracker-backed
                    // Flow, so it gets the same generous budget.
                    withTimeout(OBSERVER_TIMEOUT_SECONDS.seconds) {
                        state.observe().first { it.deadLetterCount == 1 }
                    }
                } finally {
                    db.closeAfterCancelling(scope)
                }
            }
        }
    })

private fun buildEngine(
    db: ListenUpDatabase,
    queue: PendingOperationQueue,
    state: SyncEngineState,
    sse: SyncStreamClient,
    scope: CoroutineScope,
): SyncEngine {
    val registry = ClientSyncDomainRegistry()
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
        catchUp = NoopStateCatchUp,
        syncStreamClient = sse,
        reconciler = noopSyncReconciler(registry, store, NoopStateCatchUp),
        dispatcher = dispatcher,
        presenceRefreshSignal = PresenceRefreshSignal(),
        scope = scope,
    )
}

private object NoopStateCatchUp : CatchUp {
    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}

/**
 * Fake SSE client mirroring production's `connect()`-flips-state semantics.
 * Local to this test so test fakes don't leak between files.
 */
private class FakeStateSyncStreamClient(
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
