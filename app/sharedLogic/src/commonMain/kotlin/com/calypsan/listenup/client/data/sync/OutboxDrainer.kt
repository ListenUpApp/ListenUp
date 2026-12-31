package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

private val logger = KotlinLogging.logger {}

/**
 * How long after trying the edits that wait out a server error because of a new connection another new connection
 * lets them wait. A connection that comes and goes would otherwise send every one of them each time.
 */
private val GAP_BETWEEN_EARLY_TRIES = 30.seconds

/**
 * Decides when the edits in [queue] are sent, and sends them. [SyncEngine] starts and stops it.
 *
 * It drains when:
 *
 *  1. The connection state turns to [ConnectionState.Connected]. The queue may hold ops that landed while offline
 *     (or before sign-in completed). A new connection is also reason to think that the server is well again, so ops
 *     waiting out a failure are tried now too, but not more often than [GAP_BETWEEN_EARLY_TRIES].
 *  2. A new op is enqueued, connected or not: see [canReachServer].
 *  3. The server said what it supports ([serverAnswers]), which lets go the edits held back until it did.
 *  4. An op the server answered with an error is due again ([PendingOperationQueue.observeNextRetry]).
 *  5. The server can be reached again, which makes up for whatever fell due while it couldn't.
 *  6. The person asks for it: see [sendAllSoon].
 *
 * None of them gets past [canReachServer].
 */
internal class OutboxDrainer(
    private val queue: PendingOperationQueue,
    private val state: SyncEngineState,
    private val networkMonitor: NetworkMonitor,
    private val authState: StateFlow<AuthState>,
    private val serverAnswers: Flow<Unit>,
    private val drainReconciler: DrainReconciler,
    private val scope: CoroutineScope,
) {
    private var job: Job? = null
    private val requests = Channel<Unit>(Channel.CONFLATED)

    /**
     * Whether a drain can get anywhere: there is a usable session, and the device is online or the firehose connected.
     *
     * Either is enough. The outbox pushes over the RPC/request transport, which is independent of the inbound firehose
     * stream, so a new op must drain whenever the device is online, even while the firehose is down (its reconnect
     * loop, an outage). And a live connection proves that the server is there when [networkMonitor] is wrong: it can
     * say offline on a local network without internet, or when it asks after an address other than the one in use.
     *
     * With a lapsed session every op would be refused, and another server may be answering at the address: the ops
     * stay queued until the session goes on.
     */
    private fun canReachServer(): Boolean = hasSession() && (networkMonitor.isOnline() || isConnected(state.value))

    private fun hasSession(): Boolean = authState.value is AuthState.Authenticated

    private fun isConnected(snapshot: EngineSnapshot): Boolean = snapshot.connection is ConnectionState.Connected

    /**
     * Follows what the class says it drains on, unless it does already. Suspends until it hears connections,
     * enqueues and reachability, so an op enqueued right after this returns is reliably sent.
     */
    suspend fun ensureRunning() {
        if (job?.isActive == true) return
        val hearsConnections = CompletableDeferred<Unit>()
        val hearsEnqueues = CompletableDeferred<Unit>()
        val hearsReachability = CompletableDeferred<Unit>()
        job =
            scope.launch {
                supervisorScope {
                    launch { drainOnConnections(hearsConnections) }
                    launch { serverAnswers.collect { drain() } }
                    launch { drainOnEnqueues(hearsEnqueues) }
                    launch { drainOnRetries() }
                    launch { requests.receiveAsFlow().collect { drain(ignoringWaits = true) } }
                    launch { drainOnReachable(hearsReachability) }
                }
            }
        hearsConnections.await()
        hearsEnqueues.await()
        hearsReachability.await()
    }

    /** Has every op tried, those waiting out a failure included, and returns at once: a slow server may take long. */
    fun sendAllSoon() {
        requests.trySend(Unit)
    }

    /** Stop following what it drains on, handing back the job so the caller can cancel it. */
    fun detach(): Job? = job.also { job = null }

    private suspend fun drainOnConnections(isListening: CompletableDeferred<Unit>) =
        supervisorScope {
            // Holds one, so a connection that comes during the gap has the waiting ops tried when it is over.
            val connections = Channel<Unit>(Channel.CONFLATED)
            val inGap = MutableStateFlow(false)
            launch {
                connections.receiveAsFlow().collect {
                    inGap.value = true
                    drain(ignoringWaits = true)
                    delay(GAP_BETWEEN_EARLY_TRIES)
                    inGap.value = false
                }
            }
            state
                .observe()
                .onSubscription { isListening.complete(Unit) }
                // Collapse to a Boolean transition before distinctUntilChanged. Each delivered sync frame produces a
                // fresh `Connected(lastEventId=X)` value; data-class equality treats `Connected(1)` and `Connected(2)`
                // as distinct, so `distinctUntilChanged` on the raw connection would let every frame through and
                // schedule a drain per frame: a DB walk per sync event.
                .map { isConnected(it) }
                .distinctUntilChanged()
                .filter { it }
                .collect {
                    val needsPlainDrain = inGap.value
                    connections.trySend(Unit)
                    if (needsPlainDrain) drain()
                }
        }

    private suspend fun drainOnEnqueues(isListening: CompletableDeferred<Unit>) {
        queue
            .observeEnqueueSignal()
            .onSubscription { isListening.complete(Unit) }
            .drop(1) // the replayed current value: only enqueues from now on count
            .collect { drain() }
    }

    private suspend fun drainOnRetries() =
        supervisorScope {
            // Each wave's answer replaces the one before it. The drain gets a coroutine of its own, or the answer it
            // ends with would cancel it; it belongs to this scope, so that detaching ends it too.
            queue.observeNextRetry().collectLatest { wait ->
                if (wait != null) {
                    delay(wait)
                    this@supervisorScope.launch { drain() }
                }
            }
        }

    /**
     * Drains once the device is online with a session again; a new connection does so by itself. The drain sets the
     * retry timer anew, so one that ran out in vain costs an op no more than the outage did.
     */
    private suspend fun drainOnReachable(isListening: CompletableDeferred<Unit>) {
        combine(networkMonitor.onlineFlow, authState) { isOnline, _ -> isOnline && hasSession() }
            .distinctUntilChanged()
            .onEach { isListening.complete(Unit) }
            .drop(1) // what holds already: a new connection or op drains then
            .filter { it }
            .collect { drain() }
    }

    /**
     * Drain the outbox to empty in response to a single trigger (connect-up,
     * enqueue, retry). A single [PendingOperationQueue.drain] wave dispatches
     * only one op per (domain, entityId) group, so a per-entity backlog of N
     * queued ops needs N waves to fully drain — loop immediately as long as a
     * wave made progress ([DrainOutcome.madeProgress]) and more
     * dispatchable ops remain beyond this wave's own retryable failures.
     *
     * Concurrent triggers (connect-up, enqueue, retry) coalesce because
     * [PendingOperationQueue.drain] itself is safe by construction — it serializes internally on
     * its own mutex, so no wrapping lock is needed here. What fails waits, each kind its own way:
     *  - **Server-answered retryable failures** (5xx) wait as [RetrySchedule] says, and the timer in
     *    [drainOnRetries] drains again when the first of them is due.
     *  - **Parked failures** (unreachable / idempotent lost-response) start no timer, unless the server failed the
     *    op before: that one keeps its place in the schedule. Trying a server that is down over and over would cost
     *    the ops nothing but spin pointlessly; instead the connection-up edge re-drives drain the instant the server
     *    is back.
     *  Non-retryable failures stay flagged past `MAX_RETRYABLE_ATTEMPTS` and are silently skipped.
     *
     * Does nothing while [canReachServer] says no, asked again before each wave.
     *
     * @param ignoringWaits try the ops that are waiting out a failure too, once: see [PendingOperationQueue.drain].
     */
    suspend fun drain(ignoringWaits: Boolean = false) {
        var isFirstWave = true
        while (canReachServer()) {
            val outcome =
                try {
                    queue.drain(ignoringWaits = ignoringWaits && isFirstWave)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Re-throwing here would tear down the trigger collector
                    // and silently stop all future drains. Log and continue —
                    // a future trigger will re-attempt.
                    logger.warn(e) { "Drain wave failed unexpectedly; will retry on next trigger" }
                    return
                }
            isFirstWave = false
            // Reconcile-on-drain-success: an entity whose optimistic write was INCOMPLETE (e.g. a
            // new-by-name contributor that couldn't be linked offline) stayed stale because the
            // entity-level anti-flicker shield DROPPED the server echo while this op was in flight,
            // and the op is now gone. Targeted-fetch just-sent entities so the current server state
            // lands promptly instead of waiting for the next lifecycle digest. Deliberately AFTER
            // queue.drain() returns: fetchTransient serializes on catchUpMutex (a leaf lock), which
            // must never be acquired while the queue's own drain mutex is held (non-inversion).
            drainReconciler.reconcileSentEntities(outcome.sentEntities)
            // Both this wave's server-answered retries AND its parked ops remain dispatchable (still
            // failureCount <= MAX), so subtract both to decide whether genuinely fresh backlog remains. So do
            // the ops held back behind one that is still queued: another wave now wouldn't get
            // any further. The ones passed over because they are waiting themselves are no reason either.
            val thisWavesUnsentButDispatchable =
                outcome.retryableFailures + outcome.parkedFailures + outcome.heldBack + outcome.waiting
            val backlogBeyondThisWavesFailures = outcome.remainingDispatchable > thisWavesUnsentButDispatchable
            if (!outcome.madeProgress || !backlogBeyondThisWavesFailures) return
        }
    }
}
