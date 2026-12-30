package com.calypsan.listenup.client.data.sync

import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.Flow
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.api.sync.AccessScope
import com.calypsan.listenup.client.data.sync.domains.RefreshedDomainRouter
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * Lifecycle composer for the client sync engine.
 *
 * Started on user sign-in (or app launch when already signed in). Internal order:
 *
 *   1. Verify queued-op ownership; clear if signed-in user differs.
 *   2. Run REST catch-up to completion across every registered domain.
 *   3. Seed [SyncStreamClient]'s `lastEventId` from the highest cursor.
 *   4. Connect the firehose stream.
 *
 * Catch-up and the live stream never overlap — the contract requires catch-up to fully
 * drain before live tail begins, otherwise events arrive out of order.
 *
 * On sign-out the firehose connection closes; the queue is paused (not cleared).
 *
 * The engine owns the frame collector so every connection has exactly one path
 * from [SyncStreamClient.frames] into [SyncEventDispatcher].
 */
internal class SyncEngine(
    private val registry: ClientSyncDomainRegistry,
    private val queue: PendingOperationQueue,
    private val state: SyncEngineState,
    private val store: SyncCursorStore,
    private val catchUp: CatchUp,
    private val syncStreamClient: SyncStreamClient,
    private val reconciler: SyncReconciler,
    private val dispatcher: SyncEventDispatcher,
    private val presenceRefreshSignal: PresenceRefreshSignal,
    private val scope: CoroutineScope,
    // Gates the outbox drain on device reachability rather than the sync firehose. The outbox pushes
    // over the RPC/request transport, which is independent of the inbound firehose stream — so a new op
    // (playback position, listening event, offline edit) must drain whenever the device is online,
    // even while the firehose is down. Gating on `isOnline()` (not "firehose Connected") is the fix; it
    // also spares the retry budget when the device is genuinely offline (no drain, no burned
    // attempts). Defaults to an always-online monitor so existing call sites that don't drive
    // connectivity (tests) need no change; production wires the live monitor.
    private val networkMonitor: NetworkMonitor = AlwaysOnlineNetworkMonitor,
    // The refreshed tier's router. The lifecycle-reconcile pass re-runs every refreshed domain's
    // declared refresh through it, so a dropped refresh trigger self-heals on the next foreground/reconnect
    // edge — derived from the catalog, no per-domain recovery wiring (Plan §6a).
    private val refreshedRouter: RefreshedDomainRouter = RefreshedDomainRouter([]),
    // Typed-failure forward to the connection-issue seam (spec §6.4): pass-level catch-up
    // failures surface once, typed, instead of dying in logger.warn. Defaults to a no-op so
    // existing test fixtures need no change; production wires ConnectionHealthStore.
    private val reportConnectionIssue: (AppError) -> Unit = {},
    // The live auth state driving the §6.5 gates: on SessionLapsed the firehose parks and the
    // outbox stops draining; on the SessionLapsed→Authenticated edge the firehose resumes with a
    // forced reconcile. Defaults to an always-authenticated flow (mirroring
    // AlwaysOnlineNetworkMonitor) so fixtures that don't exercise lapse gating need no change;
    // production wires the live AuthSession.authState via Koin.
    private val authState: StateFlow<AuthState> = AlwaysAuthenticatedAuthState,
    // Fires when the connected server has said what it supports, for the edits that waited to know. No default: an
    // engine that never hears it would keep those edits forever.
    private val serverAnswers: Flow<Unit>,
    private val lifecycleReconcileMinIntervalMs: Long = LIFECYCLE_RECONCILE_MIN_INTERVAL_MS,
) {
    private var frameCollectorJob: Job? = null
    private var connectionUpDrainJob: Job? = null
    private var enqueueDrainJob: Job? = null
    private var retryDrainJob: Job? = null
    private var queueDepthJob: Job? = null
    private var deadLetterCountJob: Job? = null
    private var reconnectRefreshJob: Job? = null
    private val authGate = SyncAuthGate(authState, syncStreamClient, scope) { lifecycleReconcile(force = true) }
    private var healDrainJob: Job? = null

    // The ONE shared choke point for cursor-advancing catch-up + digest reconcile — the same
    // "single dispatch seam" move the RpcChannel seam made for RPC. Every reconcile/catch-up entry
    // point ([runStart], [lifecycleReconcile], [handleCursorStale], [forceReconcile],
    // [handleAccessChanged] via [AccessReconciler]) drives
    // [CatchUp.catchUpAll] and/or [SyncReconciler.reconcileAll], both of which page the server and
    // rewrite [SyncCursorStore]. Before this guard each entry point owned a SEPARATE mutex (or none),
    // so two could page CONCURRENTLY — e.g. a scan-completion handleCursorStale racing a foreground
    // lifecycleReconcile: the overlapping-page-decode storm the cursorStale coalescer exists to
    // prevent, re-opened by the second entry point, with interleaving setCursor writes. Serializing
    // every catchUpAll/reconcileAll execution behind this one mutex makes concurrent paging
    // UNREPRESENTABLE. It wraps ONLY the paging call itself (never firehose connect/disconnect or other
    // orchestration), and is never acquired while any other engine mutex is held — the caller-level
    // coalescers ([cursorStaleMutex], [lifecycleReconcileMutex]) and [startMutex] all release their
    // bookkeeping lock BEFORE the pass runs, so there is no lock-order inversion with this guard or
    // with [PendingOperationQueue.drain]'s own internal mutex (held independently by the drain path,
    // which never pages catch-up). Each caller's DISTINCT surrounding behavior (cursorStale's coalescing + await, lifecycle's
    // debounce + digest, start's ordering) is preserved above this seam; only the paging serializes.
    private val catchUpMutex = Mutex()

    // The post-drain targeted-reconcile pair (reconcile-on-drain + DRIFT-1 heal). Shares [catchUpMutex]
    // so its by-id fetches serialize with every other cursor-advancing pull; both its passes run only
    // after queue.drain() returns, never under the drain mutex (no lock-order inversion).
    private val drainReconciler =
        DrainReconciler(
            queue = queue,
            registry = registry,
            catchUp = catchUp,
            catchUpMutex = catchUpMutex,
            refreshedRouter = refreshedRouter,
        )

    // Re-pulls the digest-less domains after each connect, so a row written mid-pass is not stepped over.
    private val unbackedTopUp = UnbackedDomainTopUp(registry, catchUp, dispatcher::holdCursorUntilCatchUp)

    // Serializes the start/stop handshake so concurrent re-entries (e.g.
    // MainActivity.onResume firing twice in quick succession → two
    // syncRepository.connectRealtime() → two engine.start()) can't race two
    // catch-up loops or two firehose connect()s. The mutex protects only the
    // bookkeeping (currentUser + engineJob assignment); the engineJob itself
    // runs the long-lived startup body outside the mutex so a different-user
    // start can cancel an in-flight startup without holding the lock across
    // catch-up.
    private val startMutex = Mutex()
    private var currentUser: String? = null
    private var engineJob: Job? = null

    // Serializes + coalesces CursorStale recovery. During initial population the server can emit
    // CursorStale repeatedly (its replay-bus floor outruns the client's reseeded cursor while the
    // scan is still writing), and the dispatcher routes each straight into handleCursorStale — on
    // top of the scan-completion reconcile. Unguarded, every signal started ANOTHER full catchUpAll
    // concurrently: overlapping page re-decodes (runaway large-object GC) that saturated the
    // dispatcher and starved the UI. This guard runs at most one recovery at a time and collapses a
    // burst of triggers into a single follow-up pass.
    private val cursorStaleMutex = Mutex()
    private var cursorStaleRunning = false
    private var cursorStalePending = false

    // Completion signals for coalesced callers. A caller that finds a recovery already running
    // (e.g. `refreshListeningHistory()` right after a large ABS import, while start()'s reconcile or
    // a scan-completion recovery is still draining) must AWAIT a forward catch-up that runs at-or-
    // after its request — otherwise it returns before the imported rows reach Room (Continue
    // Listening / streak starved until a restart). Each coalesced caller registers a deferred here
    // while the leading recovery is in flight; the leading loop snapshots the outstanding waiters at
    // the START of every pass and completes them when that pass ENDS. Because a waiter is only
    // satisfied by a pass that began after it registered (and the pending flag guarantees that pass
    // runs), the caller suspends exactly until a catch-up pass covering its request has drained.
    private val cursorStaleWaiters = mutableListOf<CompletableDeferred<Unit>>()

    // The access-gated re-derive/prune half of AccessChanged, extracted to its own concern.
    // Shares [catchUpMutex] so its server paging serializes with every other pull.
    private val accessReconciler = AccessReconciler(registry, catchUp, catchUpMutex)

    // Serializes + coalesces AccessChanged reconciles. A single access mutation fans out one frame
    // per affected recipient, and a bulk action (release, delete) can fan out a burst — routing each
    // straight into a reconcile would overlap N access-filtered fetches. This guard runs at most one
    // reconcile at a time and folds a burst into a SINGLE follow-up: the pending scopes UNION, and a
    // coarse frame (or a union that outgrows the delta budget) POISONS the follow-up to one coarse
    // pass (cheaper than a huge targeted fetch, and the safe anchor). Same shape as the CursorStale
    // coalesce, minus the completion waiters — no caller awaits an AccessChanged reconcile.
    private val accessChangedMutex = Mutex()
    private var accessChangedRunning = false
    private var accessChangedDirty = false
    private var pendingAccessCoarse = false
    private val pendingAccessCollectionIds = mutableSetOf<String>()
    private val pendingAccessBookIds = mutableSetOf<String>()

    // Serializes + debounces the standing lifecycle reconcile — the one recovery pass every
    // lifecycle edge (app-foreground via connectRealtime, firehose reconnect) funnels into.
    // Distinct from [handleCursorStale]: the live firehose tail stays UP; only forward catch-up +
    // digest re-run. A pass within [LIFECYCLE_RECONCILE_MIN_INTERVAL_MS] of the last completed
    // pass is skipped unless force = true, so onResume storms and the cold-start double-run
    // (runStart already reconciled) collapse to nothing. A forced trigger arriving mid-pass
    // schedules exactly one covering follow-up so its effect (e.g. LibraryDataChanged) is never
    // lost to the coalescing.
    private val lifecycleReconcileMutex = Mutex()
    private var lifecycleReconcileRunning = false
    private var lifecycleReconcilePending = false

    // Debounce anchor for [lifecycleReconcile]. MONOTONIC, not wall-clock: the debounce is a
    // "duration since the last completed pass" comparison, and an NTP step (back OR forward) on a
    // wall clock would arbitrarily extend or collapse the suppression window. null means "no pass
    // has completed yet" → the first trigger is never debounced.
    private var lastLifecycleReconcileMark: TimeSource.Monotonic.ValueTimeMark? = null

    // Flips to true on the last line of [runStart] for the active user. If
    // [runStart] throws before that line, the flag stays false even though
    // engineJob has completed — that's the signal start() uses to retry
    // instead of silently no-op'ing on a failed prior attempt. Reset to
    // false at the top of every fresh start (different user OR retry).
    private var currentUserStarted: Boolean = false

    /**
     * Start the engine for [currentUserId]. Idempotent under re-entry:
     *
     *  - Concurrent or sequential calls for the *same* user share a single
     *    startup; the second caller observes "already starting/started" and
     *    returns without re-running catch-up or re-connecting the firehose — provided
     *    the prior attempt is either still in flight (`engineJob.isActive`)
     *    or has completed successfully (`currentUserStarted`). If it threw
     *    before reaching the end of [runStart] the call retries the startup.
     *  - A call for a *different* user cancels the prior engine job, which
     *    propagates `CancellationException` through whatever step of
     *    [runStart] is in flight (catch-up, suspended `ready.await()` inside
     *    `ensure*` setup, `syncStreamClient.connect()`). It does NOT tear down the
     *    long-running collectors — `frameCollectorJob`, `connectionUpDrainJob`,
     *    `enqueueDrainJob`, `queueDepthJob`, `deadLetterCountJob`,
     *    `reconnectRefreshJob` are launched into [scope], not as children of
     *    `engineJob`, so they survive the
     *    cancellation. That's intentional: they're user-agnostic (the queue
     *    is wiped on user change via `clearForUserChange`, dispatcher and
     *    syncStreamClient are singletons), so leaving them in place avoids a
     *    re-subscription stampede on every user switch. Hard shutdown that
     *    must tear them down (tests, sign-out flows) goes through
     *    [stopAndJoin], which cancels each collector job explicitly.
     *
     * The caller is still suspended until the launched startup completes (or
     * is cancelled) — the existing contract that `start()` returns *after*
     * catch-up has run and the firehose is connected is preserved. External
     * cancellability comes from the engine job being a child of [scope].
     */
    suspend fun start(currentUserId: String) {
        // Whoever wants the engine asks again once the session goes on.
        if (authGate.isParked("start")) return
        val job =
            startMutex.withLock {
                if (currentUser == currentUserId &&
                    (engineJob?.isActive == true || currentUserStarted)
                ) {
                    // Same user AND the prior startup is either still in flight
                    // (engineJob.isActive) or has completed successfully
                    // (currentUserStarted). Nothing for this caller to do.
                    //
                    // The currentUserStarted check is load-bearing: if the prior
                    // runStart() threw (DB error in clearForUserChange, IO error in
                    // syncStreamClient.connect(), unexpected exception in any step), the
                    // launched job completed exceptionally — isActive is false AND
                    // currentUserStarted is false (because the flag-flip is the
                    // last line of runStart, which never ran). currentUser is still
                    // set, so without the currentUserStarted clause every subsequent
                    // start() would silently no-op forever — the recovery path
                    // SyncRepositoryImpl.forceFullResync() (which calls engine.start())
                    // would be dead. With the clause, a failed start is retryable.
                    logger.debug { "start($currentUserId) — already active for this user; no-op" }
                    return
                }
                // Different user (or first start, or retry-after-failure): cancel
                // any prior engine job so its in-flight catch-up / firehose work (or
                // its already-completed exceptional state) tears down before we
                // claim ownership.
                engineJob?.cancelAndJoin()
                currentUser = currentUserId
                currentUserStarted = false
                scope.launch { runStart(currentUserId) }.also { engineJob = it }
            }
        // Wait for the launched startup to complete (or be cancelled by a
        // subsequent different-user start). `join()` returns normally on
        // cancellation, so the caller never observes a `CancellationException`
        // from a different-user pre-emption — that's the new user's concern.
        job.join()
    }

    /**
     * The actual startup sequence, run inside the engine job so it's
     * cancellable as a unit. Order matters and is documented in the class
     * KDoc: queue ownership → catch-up → seed the resume cursor → collectors →
     * drain scheduling → state observers → firehose connect → digest reconcile →
     * refreshed-tier prime.
     */
    private suspend fun runStart(currentUserId: String) {
        // Step 1: queue ownership.
        queue.clearForUserChange(currentUserId)
        // Step 2: catch-up across all registered domains, behind the shared catch-up guard so a
        // lifecycle/cursorStale trigger racing startup can't page concurrently. Domains are pulled one after the
        // other, so without a cursor for contributors, which follow the books, this device is still pulling its
        // library for the first time (Home's "first sync"), whether that begins now or was cut off before.
        state
            .markFirstCatchUp(store.getCursor(SyncDomains.CONTRIBUTORS.name) == null) {
                catchUpMutex.withLock {
                    // Under the lock, so that no pass begun before this start can write to it afterwards.
                    reconciler.startOver()
                    catchUp.catchUpAll(registry)
                }
            }.onFailure { error -> logger.warn { "Startup catch-up did not complete: ${error.code}" } }
        // Step 3: seed the firehose resume cursor.
        syncStreamClient.seedLastEventId(store.highestCursor())
        // Step 4: collect frames before connecting so immediate frames are not dropped.
        ensureFrameCollector()
        // Step 5: schedule pending-queue drains before connecting so the
        // connection-up transition is observed and any already-queued ops
        // drain promptly. Suspend until both collectors are actively subscribed
        // — otherwise an enqueue racing the launch would be lost (StateFlow's
        // replayed value at subscribe time gets dropped, and there's nothing
        // after it).
        ensureDrainScheduling()
        // Step 5b: run the owed dead-letter/dismiss heals — re-fetch server truth for an entity whose
        // optimistic edit the server rejected, so a content-only phantom the digest can't see is
        // repaired (DRIFT-1). The heals are stored, so this first sweep also runs any a killed process
        // left owed.
        ensureHealDrain()
        // Step 5c: refresh the Discover surfaces on every reconnect. Subscribed before connect so
        // the initial start-connect is the dropped first edge (start already primed + reconciled).
        ensureReconnectRefresh()
        // Step 6: forward queue-depth and dead-letter-count observers into
        // SyncEngineState so the diagnostics surface reflects reality. Without
        // this wire-up `pendingQueueDepth` / `deadLetterCount` stay stuck
        // at 0 forever even though the queue is doing work.
        ensureStateObservers()
        // Step 6b: the auth gate — park the firehose on SessionLapsed, resume + force-reconcile
        // on the SessionLapsed→Authenticated edge (re-login). Subscribed before connect so a
        // lapse that races startup is never missed.
        authGate.ensureRunning()
        // Step 7: connect the firehose. It resumes from the highest revision of any domain, so a row written to a
        // digest-less domain during the pass sits below that and above its own cursor: hold its cursor so a live
        // frame cannot bury the row, then pull it.
        unbackedTopUp.armHolds()
        syncStreamClient.connect()
        catchUpMutex.withLock { unbackedTopUp.topUp() }
        // Step 8: digest reconciliation — compare local domain digests against the
        // server's and re-pull any domain that has drifted. Runs after the firehose connects
        // so the live tail is already in place; reconcileAll() is non-throwing. Behind the shared
        // catch-up guard: its digest repair pages the server and rewrites the cursor store too.
        catchUpMutex.withLock { reconciler.reconcileAll() }
        // Step 9: prime the refreshed tier. Its domains (preferences, server-info, presence) are
        // pulled by a server-pushed control, never by catch-up or the digest — so on a cold start,
        // and on the first start after an app-storage wipe, they had no cached row and no trigger
        // coming. That is how a user whose synced default speed is 2x got a book at 1x: the player
        // reads the preferences cache, and nothing had ever filled it. refreshAll() guards each
        // refetch individually and never throws, so an offline start just leaves the cache empty.
        refreshedRouter.refreshAll()
        // All steps succeeded — flag the user's setup complete so a subsequent
        // start() for the same user is a no-op. If any step above threw, this
        // line is never reached, the flag stays false, and start() retries.
        currentUserStarted = true
        // Stamp the lifecycle-reconcile debounce clock: runStart just did the equivalent work
        // (forward catch-up + digest reconcile), so the connectRealtime() foreground reconcile
        // that immediately follows a cold start is debounced instead of redundantly re-draining.
        lifecycleReconcileMutex.withLock { lastLifecycleReconcileMark = TimeSource.Monotonic.markNow() }
    }

    fun stop() {
        // stop() is non-suspend so it can't take the startMutex. That means
        // the engineJob/currentUser writes below can race a concurrent start()
        // and lose: if start() is inside withLock between assigning currentUser
        // and assigning engineJob when stop() runs, stop's nulls land first and
        // start's writes overwrite them — net result is engine continues running
        // as if stop() never happened. This is acceptable because:
        //
        //   1. The production disconnect path does NOT call stop() — it goes
        //      through [SyncRepository.disconnect] → [stopAndJoin], which takes
        //      startMutex and join()s every collector, so it can't race a start().
        //      stop() is retained as the non-suspending soft variant for tests and
        //      any caller that doesn't need hard-shutdown semantics.
        //   2. Any caller that needs hard-shutdown semantics uses [stopAndJoin].
        //
        // If a caller is added later that calls stop() AND depends on its race
        // semantics, promote this to `suspend` + `startMutex.withLock { ... }`.
        //
        // Note: cancelling engineJob propagates CancellationException through
        // an in-flight runStart() (catch-up, ensure* setup, syncStreamClient.connect),
        // but does NOT cancel the long-running collectors below — they're
        // launched into [scope], not as children of engineJob. We cancel them
        // explicitly here.
        engineJob?.cancel()
        engineJob = null
        currentUser = null
        currentUserStarted = false
        frameCollectorJob?.cancel()
        frameCollectorJob = null
        connectionUpDrainJob?.cancel()
        connectionUpDrainJob = null
        enqueueDrainJob?.cancel()
        enqueueDrainJob = null
        retryDrainJob?.cancel()
        retryDrainJob = null
        queueDepthJob?.cancel()
        queueDepthJob = null
        deadLetterCountJob?.cancel()
        deadLetterCountJob = null
        reconnectRefreshJob?.cancel()
        reconnectRefreshJob = null
        authGate.detach()?.cancel()
        healDrainJob?.cancel()
        healDrainJob = null
        syncStreamClient.disconnect()
    }

    /**
     * Manually drop and re-establish the sync firehose. Backs the offline-banner
     * "Retry" action: the automatic backoff loop may be mid-sleep when the user
     * regains connectivity, so we tear the connection down and immediately
     * re-open it. [SyncStreamClient.connect] resumes from the stored `Last-Event-Id`,
     * so no events are missed; the connection-state transition flows back through
     * [SyncEngineState] and drives the reachability indicator.
     */
    suspend fun reconnect() {
        if (authGate.isParked("reconnect")) return
        // Join, don't just cancel: connect()'s guard reads Job.isActive, which is already false for a
        // cancelled-but-unfinished loop — so a fire-and-forget disconnect lets two subscription loops
        // run at once, sharing one resume cursor and one frame bus.
        syncStreamClient.disconnectAndJoin()
        syncStreamClient.connect()
    }

    /**
     * The firehose half of the unified recover seam (see
     * [com.calypsan.listenup.client.data.repository.SyncRepository.recoverRealtime]): re-open a dead
     * sync firehose, then run a data pull. Re-opens the connection ONLY when it is not already
     * [ConnectionState.Connected], so a normal foreground on a live firehose does not churn it (no
     * flicker) — the "reconnects only on relaunch" gap was that no user action re-opened a firehose
     * that died while backgrounded. [reconnect] resumes from the stored `Last-Event-Id`, so no events
     * are missed. [lifecycleReconcile] runs regardless (it's the debounced catch-up + digest pass).
     *
     * On a live connection it first sends what is still queued, waits or not: someone who comes back to the app, or
     * asks it to sync, shouldn't have to sit out the wait of an edit the server failed to take earlier. A re-opened
     * connection does the same by itself (see [ensureDrainScheduling]).
     *
     * URL re-resolution and any streaming-client rebuild are the repository seam's responsibility
     * (it owns [com.calypsan.listenup.client.data.connection.ConnectionCoordinator]); this method
     * owns the firehose lifecycle + reconcile. [forceReconcile] bypasses the reconcile debounce for
     * the explicit pull-to-refresh gesture (foreground/Retry keep the default debounced pass).
     */
    suspend fun recoverRealtime(forceReconcile: Boolean = false) {
        if (state.value.connection !is ConnectionState.Connected) {
            logger.info { "recoverRealtime: firehose is ${state.value.connection}; re-opening" }
            reconnect()
        } else if (canReachServer()) {
            runDrain(ignoringWaits = true)
        }
        lifecycleReconcile(force = forceReconcile)
    }

    /**
     * Force a digest reconciliation across all registered domains, re-pulling any that
     * have drifted from the server. Unlike [start], this runs even when the engine is
     * already active — used after a server-side restore (a wholesale DB swap that is not
     * announced on the sync firehose, and which [start] cannot detect because it no-ops
     * when already running). [SyncReconciler.reconcileAll] is non-throwing and is the
     * same digest re-pull that [start] performs as its final step.
     */
    suspend fun forceReconcile() {
        // Behind the shared catch-up guard so a post-restore reconcile can't page concurrently with
        // an in-flight lifecycle/cursorStale/start catch-up (both rewrite the cursor store).
        catchUpMutex.withLock { reconciler.reconcileAll() }
    }

    /**
     * The standing recovery pass every lifecycle edge funnels into — app-foreground (via
     * [com.calypsan.listenup.client.data.repository.SyncRepository.connectRealtime]) and firehose
     * reconnect ([runReconnectRefresh]). Removes the "restart required" failure class structurally:
     * anything a live event or control frame dropped while the app was backgrounded or the firehose
     * was down self-heals on the next edge.
     *
     * Ordering is load-bearing:
     *  1. **Forward catch-up FIRST** ([CatchUp.catchUpAll]) — drains rows written server-side ABOVE
     *     the client's cursor (exactly what a `FirehoseSuppressed` bulk write produces). The digest
     *     reconcile is blind to these: it fingerprints AT the cursor, so above-cursor rows are
     *     excluded from both sides' digests.
     *  2. **Digest reconcile SECOND** ([SyncReconciler.reconcileAll]) — repairs in-place divergence
     *     at/below the cursor.
     *  3. **Refreshed-tier recovery** — re-run every refreshed domain's refresh (presence, server-info,
     *     preferences) so a dropped control frame heals on this edge too.
     *
     * Coalesced + debounced: a pass within [LIFECYCLE_RECONCILE_MIN_INTERVAL_MS] of the last is
     * skipped unless [force] is true, so rapid foreground/reconnect edges collapse to one pass.
     * A [force] = true trigger arriving while a pass runs schedules exactly one covering follow-up.
     * Unlike [handleCursorStale] this never tears down the firehose connection — the live tail is healthy.
     */
    suspend fun lifecycleReconcile(force: Boolean = false) {
        if (authGate.isParked("lifecycleReconcile")) return
        val shouldLead =
            lifecycleReconcileMutex.withLock {
                when {
                    lifecycleReconcileRunning -> {
                        // A pass is already in flight. A forced trigger needs a covering follow-up so
                        // its effect isn't lost to coalescing; a debounced trigger folds into it.
                        if (force) lifecycleReconcilePending = true
                        false
                    }

                    force || debounceElapsedLocked() -> {
                        lifecycleReconcileRunning = true
                        true
                    }

                    else -> {
                        false
                    } // within the debounce window and not forced → drop
                }
            }
        if (!shouldLead) return
        // Set true ONLY on the loop's normal-exit branch, where this coroutine clears
        // running/pending under the lock and ends the loop. It gates the finally so cleanup is
        // ownership-scoped: a normally-completed leader must NOT touch shared state in finally,
        // because a follow-on leader may already own it (the cross-leader stomp this guards).
        var ledToCompletion = false
        try {
            var more = true
            while (more) {
                runLifecycleReconcilePass()
                more =
                    lifecycleReconcileMutex.withLock {
                        lastLifecycleReconcileMark = TimeSource.Monotonic.markNow()
                        if (lifecycleReconcilePending) {
                            lifecycleReconcilePending = false
                            true
                        } else {
                            lifecycleReconcileRunning = false
                            ledToCompletion = true
                            false
                        }
                    }
            }
        } finally {
            // Ownership-scoped cleanup. On normal completion the loop already cleared the flags under
            // the lock, so this does nothing — reaching in would let a returning leader stomp a NEW
            // leader's in-flight pass (and silently drop its forced follow-up). This reset therefore
            // fires ONLY when a pass threw or was cancelled before the loop's normal exit, and it does
            // the read+reset entirely under the lock so no unsynchronized flag read remains.
            if (!ledToCompletion) {
                // NonCancellable: this cleanup usually runs BECAUSE the pass was cancelled, and the
                // mutex may be momentarily contended by another trigger — a bare `withLock` would then
                // throw CancellationException and leave `running` stuck true forever, permanently
                // no-op'ing every future reconcile (the "restart required" class this engine kills).
                withContext(NonCancellable) {
                    lifecycleReconcileMutex.withLock {
                        lifecycleReconcileRunning = false
                        lifecycleReconcilePending = false
                    }
                }
            }
        }
    }

    /** Whether the debounce window has elapsed since the last completed pass. MUST hold [lifecycleReconcileMutex]. */
    private fun debounceElapsedLocked(): Boolean {
        val lastMark = lastLifecycleReconcileMark ?: return true
        return lastMark.elapsedNow() >= lifecycleReconcileMinIntervalMs.milliseconds
    }

    /** One lifecycle reconcile pass: forward catch-up → digest reconcile → refreshed-tier recovery. */
    private suspend fun runLifecycleReconcilePass() {
        when (val result = catchUpMutex.withLock { catchUp.catchUpAll(registry) }) {
            is AppResult.Success -> {}

            is AppResult.Failure -> {
                logger.warn {
                    "Lifecycle catch-up failed: ${result.error.code}; continuing to digest reconcile"
                }
                reportConnectionIssue(result.error)
            }
        }
        // reconcileAll is non-throwing; the router guards each refresh individually. Behind the
        // shared catch-up guard: its digest repair pages the server and rewrites the cursor store.
        catchUpMutex.withLock { reconciler.reconcileAll() }
        // Re-run every refreshed domain's declared refresh so a dropped refresh trigger (presence, server-info,
        // preferences) self-heals on this lifecycle edge — derived from the catalog, not hand-dispatched.
        refreshedRouter.refreshAll()
        // PUSH as well as pull. Every lifecycle edge (foreground, pull-to-refresh, reconnect) funnels
        // through here, and until now it only PULLED — catch-up + reconcile + refresh — so a parked
        // outbox op could strand indefinitely: a single RPC timeout parks an edit while the firehose
        // stream stays up, no Connected edge ever fires (the only other drain trigger besides a fresh
        // enqueue), and pull-to-refresh — the one manual action the user is given — never drained it.
        // Draining here makes every foreground and every pull-to-refresh also drive parked ops, so
        // "N pending" can't sit forever. Gated on device reachability + a usable session exactly like
        // the enqueue trigger (see ensureDrainScheduling); queue.drain() single-flights on its own
        // mutex, so this can't race the connection-up / enqueue drains.
        if (networkMonitor.isOnline() && authState.value is AuthState.Authenticated) {
            runDrain()
        }
    }

    /**
     * Recover from a server-issued `SyncControl.CursorStale`. The dispatcher
     * invokes this when the sync firehose announces that the client's
     * `Last-Event-Id` precedes the bus's live-tail replay floor.
     *
     * The recovery sequence is intentionally explicit at this layer so the
     * ordering is auditable in one place:
     *  1. Disconnect the firehose so the catch-up REST pass cannot interleave with
     *     a live-tail frame whose revision the cursor store hasn't recorded yet.
     *  2. Run catch-up across every registered domain. Each domain's catch-up
     *     advances [store] as it drains; per-domain failures are logged but do
     *     not abort the loop — one slow domain shouldn't strand the rest.
     *  3. Reseed the stream client's `lastEventId` from the new high-water cursor.
     *     Without this, the reconnect would re-issue the request with the
     *     stale `Last-Event-Id`, the server would emit `CursorStale` again,
     *     and the loop would spin forever (the H1 bug).
     *  4. Reconnect the firehose. Live tail resumes from the new cursor.
     */
    internal suspend fun handleCursorStale() {
        // Coalesce: if a recovery is already running, request a single follow-up pass instead of
        // starting a concurrent catchUpAll, and AWAIT that follow-up so the caller does not return
        // before the rows its request needs have drained. The leading caller drains the pending flag
        // in a loop so a burst of triggers collapses to one follow-up pass, and completes each
        // coalesced waiter when the pass that began after its request ends.
        val coalescedWaiter =
            cursorStaleMutex.withLock {
                if (cursorStaleRunning) {
                    cursorStalePending = true
                    CompletableDeferred<Unit>().also { cursorStaleWaiters += it }
                } else {
                    cursorStaleRunning = true
                    null
                }
            }
        if (coalescedWaiter != null) {
            // Suspend until the leading loop's next pass (forced by the pending flag we just set)
            // completes and resolves this waiter. join() returns normally on cancellation, so a
            // cancelled recovery propagates through the leading caller, not here.
            coalescedWaiter.join()
            return
        }

        // `more` turns false ONLY where the loop below clears cursorStaleRunning under the lock; after
        // that a follow-on leader may own the shared state, so the finally must not touch it.
        var more = true
        try {
            while (more) {
                // Snapshot the waiters registered BEFORE this pass starts. They are satisfied the
                // moment this pass ends — it began after their request, so it covers it.
                val satisfiedByThisPass = cursorStaleMutex.withLock { drainWaiters() }
                var passSucceeded = false
                try {
                    runCursorStaleRecovery()
                    passSucceeded = true
                } finally {
                    // The snapshot is already OUT of cursorStaleWaiters, so the outer finally can
                    // never see it — resolving it here is the only thing standing between a failed
                    // pass and a coalesced caller suspended for the life of the process. Complete on
                    // a served request; cancel when the pass threw or was cancelled, matching the
                    // outer cleanup's "cancelled, not completed" contract (join() returns normally
                    // either way, so the caller is released without observing an exception).
                    releaseWaiters(satisfiedByThisPass, served = passSucceeded)
                }
                more =
                    cursorStaleMutex.withLock {
                        if (cursorStalePending) {
                            cursorStalePending = false
                            true
                        } else {
                            cursorStaleRunning = false
                            false
                        }
                    }
            }
        } finally {
            // Cleanup belongs to the leader that did not finish its loop: it fires when a recovery
            // threw or was cancelled, so a future CursorStale can still recover. Any waiters
            // still outstanding (their covering pass never completed) must be released so coalesced
            // callers are not stranded — cancelled, not completed, since their request was not served.
            if (more) {
                // NonCancellable for the same reason as lifecycleReconcile's cleanup: a contended
                // `withLock` on the cancellation path would throw and strand `cursorStaleRunning` true,
                // wedging all future CursorStale recovery.
                val stranded =
                    withContext(NonCancellable) {
                        cursorStaleMutex.withLock {
                            cursorStaleRunning = false
                            cursorStalePending = false
                            drainWaiters()
                        }
                    }
                stranded.forEach { it.cancel() }
            }
        }
    }

    /** Remove and return all outstanding cursor-stale waiters. MUST be called holding [cursorStaleMutex]. */
    private fun drainWaiters(): List<CompletableDeferred<Unit>> {
        if (cursorStaleWaiters.isEmpty()) return []
        val snapshot = cursorStaleWaiters.toList()
        cursorStaleWaiters.clear()
        return snapshot
    }

    /**
     * Release [waiters] without suspending: complete them when the pass that covered them [served]
     * the request, cancel them when it threw or was cancelled. Neither call can throw, so a caller's
     * `finally` can rely on every waiter being resolved.
     */
    private fun releaseWaiters(
        waiters: List<CompletableDeferred<Unit>>,
        served: Boolean,
    ) {
        for (waiter in waiters) {
            if (served) waiter.complete(Unit) else waiter.cancel()
        }
    }

    private suspend fun runCursorStaleRecovery() {
        logger.info { "CursorStale recovery — disconnect → catchUp → reseed → reconnect" }
        syncStreamClient.disconnectAndJoin()
        when (val result = catchUpMutex.withLock { catchUp.catchUpAll(registry) }) {
            is AppResult.Success -> {}

            is AppResult.Failure -> {
                logger.warn {
                    "Catch-up failed during CursorStale recovery: ${result.error.code}; continuing to reconnect"
                }
                reportConnectionIssue(result.error)
            }
        }
        val newCursor = store.highestCursor()
        syncStreamClient.reseed(newCursor)
        // As at start: the stream resumes above every domain's cursor, so hold the digest-less ones, then pull them.
        unbackedTopUp.armHolds()
        syncStreamClient.connect()
        catchUpMutex.withLock { unbackedTopUp.topUp() }
        // A dropped-then-restored firehose may have missed an ActiveSessionsChanged nudge while
        // disconnected. Ping presence so the social repos re-fetch their ACL-filtered RPCs — the
        // Never-Stranded fallback for presence across a reconnect.
        presenceRefreshSignal.ping()
    }

    /**
     * Recover from an `AccessChanged` control signal: the caller's accessible set may have changed
     * without a book row mutating (a collection shared/unshared, a share's permission changed, a book
     * released into a collection they can see). [scope] names the affected entities for a targeted
     * delta, or is `null` for a coarse whole-library re-derive (the safe anchor). The actual
     * re-derive/prune lives in [AccessReconciler]; this method is the coalescer in front of it.
     *
     * Coalesce: a single access mutation fans out one frame per recipient and a bulk action a whole
     * burst, so an unguarded reconcile would overlap N access-filtered fetches. At most one reconcile
     * runs at a time; frames that arrive while one is in flight FOLD into a single follow-up — their
     * scopes union, and a coarse frame (or a union that outgrows the delta budget) poisons the
     * follow-up to one coarse pass. Unlike [handleCursorStale] the firehose tail is never torn down (no
     * cursor was lost, only visibility shifted); and no caller awaits this, so there are no
     * completion waiters — a fire-and-forget signal.
     */
    internal suspend fun handleAccessChanged(scope: AccessScope?) {
        val leader =
            accessChangedMutex.withLock {
                accumulateAccessChange(scope)
                if (accessChangedRunning) {
                    false
                } else {
                    accessChangedRunning = true
                    true
                }
            }
        if (!leader) return

        // The last drained work: None means the drain below cleared the running flag under the lock, and
        // from then on a follow-on leader may own that state, so the finally must not touch it.
        var work: PendingAccessChange? = null
        try {
            // One retry budget per leader activation: a failed scope is re-folded into the
            // accumulator exactly once; if the retry fails too, the reconnect / next
            // AccessChanged edge is the backstop (AccessReconciler KDoc). A fresh frame
            // later starts a fresh leader with a fresh budget.
            var requeueGranted = true
            while (true) {
                work = accessChangedMutex.withLock { drainAccumulatedAccessChange() }
                val outcome =
                    when (work) {
                        PendingAccessChange.None -> break
                        PendingAccessChange.Coarse -> accessReconciler.reconcile(null)
                        is PendingAccessChange.Delta -> accessReconciler.reconcile(work.scope)
                    }
                if (outcome is AccessReconcileOutcome.Requeue) {
                    if (requeueGranted) {
                        requeueGranted = false
                        accessChangedMutex.withLock { accumulateAccessChange(outcome.retryScope) }
                    } else {
                        logger.warn {
                            "AccessChanged reconcile failed after retry — deferring to reconnect/coarse backstop"
                        }
                    }
                }
            }
            // End of this leader activation: re-fire every access-sensitive refreshed domain against the
            // caller's NEW accessible set. Deliberately AFTER the loop, never before it: on GRANT, a
            // refetch before the books delta landed would see a roster whose newly-granted row is dropped
            // at the local enrichment join (presence does not re-emit when the books mirror later fills),
            // leaving it stale until the poll. The leader single-flight flag is already cleared here (drain
            // → None), so an access-sensitive refresh must be idempotent and concurrency-safe (a future
            // Refetch domain would need its own single-flight). Fires once per leader activation.
            refreshedRouter.refreshAccessSensitive()
        } finally {
            // Cleanup belongs to the leader that did not finish its loop: a leader that drained to None
            // already released the state and may have been succeeded while it refreshed. Runs
            // NonCancellable, like the CursorStale cleanup, so a contended withLock on the
            // cancellation path can't strand accessChangedRunning = true and wedge every future
            // AccessChanged.
            if (work != PendingAccessChange.None) {
                withContext(NonCancellable) {
                    accessChangedMutex.withLock { resetAccessChangeState() }
                }
            }
        }
    }

    /** Fold [scope] into the pending accumulator. `null` poisons the follow-up to coarse. MUST hold [accessChangedMutex]. */
    private fun accumulateAccessChange(scope: AccessScope?) {
        accessChangedDirty = true
        if (scope == null) {
            pendingAccessCoarse = true
        } else {
            pendingAccessCollectionIds += scope.collectionIds
            pendingAccessBookIds += scope.bookIds
        }
    }

    /**
     * Take the accumulated pending work and clear it, choosing coarse vs delta. Returns
     * [PendingAccessChange.None] (and clears `accessChangedRunning`) when nothing is pending — the
     * leader's loop-exit under the lock. A union that outgrows [ACCESS_DELTA_MAX_BOOKS], or any
     * coarse frame, collapses to one coarse pass. MUST hold [accessChangedMutex].
     */
    private fun drainAccumulatedAccessChange(): PendingAccessChange {
        if (!accessChangedDirty) {
            accessChangedRunning = false
            return PendingAccessChange.None
        }
        accessChangedDirty = false
        val coarse =
            pendingAccessCoarse ||
                pendingAccessCollectionIds.size > ACCESS_DELTA_MAX_BOOKS ||
                pendingAccessBookIds.size > ACCESS_DELTA_MAX_BOOKS
        val result =
            if (coarse) {
                PendingAccessChange.Coarse
            } else {
                PendingAccessChange.Delta(
                    AccessScope(pendingAccessCollectionIds.toList(), pendingAccessBookIds.toList()),
                )
            }
        pendingAccessCoarse = false
        pendingAccessCollectionIds.clear()
        pendingAccessBookIds.clear()
        return result
    }

    /** Clear all AccessChanged coalesce state after an abnormal exit. MUST hold [accessChangedMutex]. */
    private fun resetAccessChangeState() {
        accessChangedRunning = false
        accessChangedDirty = false
        pendingAccessCoarse = false
        pendingAccessCollectionIds.clear()
        pendingAccessBookIds.clear()
    }

    /** Stop the firehose and wait until the frame collector is fully cancelled. Used by tests and deterministic shutdown paths. */
    suspend fun stopAndJoin() {
        startMutex.withLock {
            val engine = engineJob
            val collector = frameCollectorJob
            val connectionUp = connectionUpDrainJob
            val enqueue = enqueueDrainJob
            val retry = retryDrainJob
            val depth = queueDepthJob
            val deadLetters = deadLetterCountJob
            val reconnectRefresh = reconnectRefreshJob
            val authGateJob = authGate.detach()
            val healDrain = healDrainJob
            engineJob = null
            currentUser = null
            currentUserStarted = false
            frameCollectorJob = null
            connectionUpDrainJob = null
            enqueueDrainJob = null
            retryDrainJob = null
            queueDepthJob = null
            deadLetterCountJob = null
            reconnectRefreshJob = null
            healDrainJob = null
            engine?.cancelAndJoin()
            collector?.cancelAndJoin()
            connectionUp?.cancelAndJoin()
            enqueue?.cancelAndJoin()
            retry?.cancelAndJoin()
            depth?.cancelAndJoin()
            deadLetters?.cancelAndJoin()
            reconnectRefresh?.cancelAndJoin()
            authGateJob?.cancelAndJoin()
            healDrain?.cancelAndJoin()
            syncStreamClient.disconnectAndJoin()
        }
    }

    private suspend fun ensureFrameCollector() {
        if (frameCollectorJob?.isActive == true) return
        // Await active subscription before returning — the stream client publishes frames on a
        // `replay = 0` SharedFlow, so a frame emitted before this collector subscribes is dropped.
        // `runStart` calls this before `connect()`, so without the barrier the first live frames
        // (and the initial `Connected` transition) could land before the collector attaches. Mirrors
        // the same `onSubscription`/`ready.await()` barrier `ensureDrainScheduling` uses.
        val ready = CompletableDeferred<Unit>()
        frameCollectorJob =
            scope.launch {
                syncStreamClient.frames
                    .onSubscription { ready.complete(Unit) }
                    .collect { frame ->
                        // Guard per frame so one bad event logs and the firehose collector keeps
                        // running, rather than dying (sync stops) or killing the process on K/N.
                        try {
                            dispatcher.handle(frame)
                        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logger.warn(e) { "Sync frame handling failed; firehose collector continues" }
                        }
                    }
            }
        ready.await()
    }

    /**
     * Wire the four reactive triggers for [PendingOperationQueue.drain]:
     *
     *  1. Connection state transitions to [ConnectionState.Connected]. The
     *     queue may hold ops that landed while offline (or before sign-in
     *     completed). Draining on connect is what makes "local-first writes
     *     reach the server" actually work. A new connection is also reason to think that
     *     the server is well again, so ops waiting out a failure are tried now too.
     *  2. New op enqueued. If we're already connected, drain immediately;
     *     otherwise the connection-up trigger will pick it up.
     *  3. The server said what it supports ([serverAnswers]), which lets go the edits held back until it did.
     *
     *  4. An op the server answered with an error is due again
     *     ([PendingOperationQueue.observeNextRetry]).
     *
     * The enqueue trigger uses [PendingOperationQueue.observeEnqueueSignal]'s
     * monotonic counter and `drop(1)` to ignore the replayed current value at
     * subscription time — we only care about *new* enqueues from this point
     * forward. The connection-up trigger uses [SyncEngineState.observe]'s
     * StateFlow directly because the current connection state is itself the
     * signal we want to react to.
     *
     * Suspends until both collectors are actively subscribed via
     * [onSubscription] — so a caller that enqueues immediately after
     * `start()` returns will reliably trigger a drain.
     */
    private suspend fun ensureDrainScheduling() {
        if (connectionUpDrainJob?.isActive != true) {
            val ready = CompletableDeferred<Unit>()
            connectionUpDrainJob =
                scope.launch {
                    val connected =
                        state
                            .observe()
                            .onSubscription { ready.complete(Unit) }
                            // Collapse to a Boolean transition before distinctUntilChanged.
                            // Each delivered sync frame produces a fresh `Connected(lastEventId=X)`
                            // value; data-class equality treats `Connected(1)` and
                            // `Connected(2)` as distinct, so `distinctUntilChanged` on the
                            // raw connection would let every frame through and schedule a
                            // drain per frame — a DB walk per sync event. We only want to
                            // fire on the Disconnected/Connecting → Connected edge.
                            .map { it.connection is ConnectionState.Connected }
                            .distinctUntilChanged()
                            .filter { it }
                    val answered = serverAnswers.filter { canReachServer() }
                    merge(connected.map { true }, answered.map { false }).collect { runDrain(ignoringWaits = it) }
                }
            ready.await()
        }
        if (enqueueDrainJob?.isActive != true) {
            val ready = CompletableDeferred<Unit>()
            enqueueDrainJob =
                scope.launch {
                    queue
                        .observeEnqueueSignal()
                        .onSubscription { ready.complete(Unit) }
                        .drop(1) // ignore the StateFlow's replayed current value
                        // Gate on device reachability AND a usable session, NOT the sync firehose. The
                        // outbox pushes over the RPC/request transport, which is independent of the
                        // inbound firehose stream — so a new op must drain whenever the device is online, even
                        // while the firehose is down (its reconnect loop, an outage, etc.). Gating on
                        // firehose-Connected silently stranded playback progress + edits whenever the firehose
                        // wasn't up. When offline we skip the drain so the op's retry budget isn't burned
                        // against an unreachable server; the connection-up trigger + reconnection
                        // supervisor recover it on the next edge. With a lapsed session every drain wave
                        // would 401 and burn the op's retry budget against a server that can't accept it —
                        // queue semantics unchanged: paused, never cleared; ops drain after re-auth.
                        .filter { canReachServer() }
                        .collect { runDrain() }
                }
            ready.await()
        }
        if (retryDrainJob?.isActive != true) {
            retryDrainJob =
                scope.launch {
                    // Each wave's answer replaces the one before it. The drain gets a coroutine of its own, or the
                    // answer it ends with would cancel it.
                    queue.observeNextRetry().collectLatest { wait ->
                        if (wait != null) {
                            delay(wait)
                            scope.launch { runDrain() }
                        }
                    }
                }
        }
    }

    private fun canReachServer(): Boolean = networkMonitor.isOnline() && authState.value is AuthState.Authenticated

    /**
     * Drain [PendingOperationQueue.observeHealRequests]: each entry is an entity whose optimistic
     * outbox edit dead-lettered or was dismissed, leaving a value the server never accepted. Because
     * the local `(id, revision)` is unchanged, no digest reconcile, `?since=` catch-up, or firehose echo
     * repairs a content-only divergence — a targeted by-id re-fetch is the only thing that does
     * (DRIFT-1). The heal channel is UNLIMITED-buffered, so a dead-letter that happens before this
     * collector starts is queued, not lost — no subscribe-readiness handshake is needed. Not gated
     * on connectivity here: [healEntity]'s fetch fails cleanly when offline, and dropping the request
     * would strand the phantom.
     */
    private fun ensureHealDrain() {
        if (healDrainJob?.isActive == true) return
        healDrainJob =
            scope.launch {
                drainReconciler.healSweepTriggers(state.observe().map { it.connection }).collect {
                    drainReconciler.healOwed()
                }
            }
    }

    /**
     * Refresh the Discover surfaces on every reconnect — NOT the initial start-connect.
     *
     * The offline→online path ([ReconnectionSupervisor] → [SyncStreamClient.reconnectNow]) only resumes the
     * firehose stream; without this the leaderboard stays stale until the server happens to emit a
     * `CursorStale`. On each reconnect edge we run [lifecycleReconcile] — forward catch-up (draining
     * rows written above the cursor during the outage), digest reconcile (refreshing
     * `public_profiles` → the leaderboard), and a presence ping so currently-listening re-fetches.
     * The activity feed is now a Room-mirrored sync domain, so catch-up/live-tail keep it current
     * with no separate prime.
     *
     * Subscribed before [SyncStreamClient.connect] and [drop]ping the first Connected, so the initial
     * start-connect (already covered by [runStart]'s reconcile) does not double-fire.
     */
    private suspend fun ensureReconnectRefresh() {
        if (reconnectRefreshJob?.isActive == true) return
        val ready = CompletableDeferred<Unit>()
        reconnectRefreshJob =
            scope.launch {
                state
                    .observe()
                    .onSubscription { ready.complete(Unit) }
                    .map { it.connection is ConnectionState.Connected }
                    .distinctUntilChanged()
                    .filter { it }
                    .drop(1) // skip the initial start-connect; runStart already primed + reconciled
                    .collect { runReconnectRefresh() }
            }
        ready.await()
    }

    private suspend fun runReconnectRefresh() {
        // A reconnect may have missed live events while the firehose was down. Funnel into the one
        // lifecycle reconcile: forward catch-up drains rows written above the cursor during the
        // outage (the digest can't see them), digest repairs below-cursor divergence, and the
        // presence ping re-fetches currently-listening. force = true bypasses the debounce so a
        // reconnect edge always heals.
        lifecycleReconcile(force = true)
    }

    /**
     * Forward the queue's depth and dead-letter-count flows into [SyncEngineState]
     * so the diagnostics surface (Renovation §2.10) reflects reality. Without
     * this wire-up, [SyncEngineState.setQueueDepth] and
     * [SyncEngineState.setDeadLetterCount] are dead writers — nothing invokes
     * them, and the snapshot fields stay at 0 forever.
     *
     * Suspends until both collectors have begun collecting via [onStart] so
     * callers observing state immediately after `start()` returns see the
     * live values, not the initial zeros. Room's `Flow<Int>` is a cold flow,
     * so `onStart` (not `onSubscription`, which is StateFlow/SharedFlow-only)
     * is the right hook to signal "we're collecting now."
     */
    private suspend fun ensureStateObservers() {
        if (queueDepthJob?.isActive != true) {
            val ready = CompletableDeferred<Unit>()
            queueDepthJob =
                scope.launch {
                    queue
                        .observeQueueDepth()
                        .onStart { ready.complete(Unit) }
                        .collect { depth ->
                            try {
                                state.setQueueDepth(depth)
                            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                logger.warn(e) { "Queue-depth observer failed; engine continues" }
                            }
                        }
                }
            ready.await()
        }
        if (deadLetterCountJob?.isActive != true) {
            val ready = CompletableDeferred<Unit>()
            deadLetterCountJob =
                scope.launch {
                    queue
                        .observeDeadLetterCount()
                        .onStart { ready.complete(Unit) }
                        .collect { count ->
                            try {
                                state.setDeadLetterCount(count)
                            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                logger.warn(e) { "Dead-letter-count observer failed; engine continues" }
                            }
                        }
                }
            ready.await()
        }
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
     *    [ensureDrainScheduling] drains again when the first of them is due.
     *  - **Parked failures** (unreachable / idempotent lost-response) start no timer. Trying a server
     *    that is down over and over would cost the ops nothing but spin pointlessly; instead the
     *    connection-up edge re-drives drain the instant the server is back.
     *  Non-retryable failures stay flagged past `MAX_RETRYABLE_ATTEMPTS` and are silently skipped.
     *
     * @param ignoringWaits try the ops that are waiting out a failure too, once: see [PendingOperationQueue.drain].
     */
    private suspend fun runDrain(ignoringWaits: Boolean = false) {
        var isFirstWave = true
        while (true) {
            val outcome =
                try {
                    queue.drain(ignoringWaits = ignoringWaits && isFirstWave)
                } catch (e: kotlinx.coroutines.CancellationException) {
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

    private companion object {
        // Debounce floor for [lifecycleReconcile]. Guards against onResume storms: a full pass is
        // ~20 cheap catch-up GETs (empty pages when idle) + ~20 digest GETs — fine on a genuine
        // edge, wasteful at 1 Hz. force = true (reconnect, LibraryDataChanged) bypasses it.
        const val LIFECYCLE_RECONCILE_MIN_INTERVAL_MS = 30_000L
    }
}

/**
 * The largest coalesced AccessChanged scope the client will still fetch as a delta. A pending union
 * bigger than this collapses to one coarse re-derive — cheaper than an enormous targeted fetch, and
 * the safe anchor. Mirrors the server's `DELTA_MAX_BOOKS`.
 */
private const val ACCESS_DELTA_MAX_BOOKS = 200

/** The coalesced AccessChanged work the leader loop pulls each pass: nothing, a coarse re-derive, or a scoped delta. */
private sealed interface PendingAccessChange {
    /** No pending work — the leader loop exits. */
    data object None : PendingAccessChange

    /** A coarse whole-library re-derive (a coarse frame arrived, or the union outgrew the delta budget). */
    data object Coarse : PendingAccessChange

    /** A scoped delta over the unioned affected entities. */
    data class Delta(
        val scope: AccessScope,
    ) : PendingAccessChange
}

/**
 * Fallback [NetworkMonitor] that always reports online. Defaults [SyncEngine]'s monitor so unit tests
 * that don't exercise offline gating need no change; production always wires the live platform
 * monitor via Koin.
 */
private object AlwaysOnlineNetworkMonitor : NetworkMonitor {
    override fun isOnline(): Boolean = true

    override val onlineFlow: StateFlow<Boolean> = MutableStateFlow(true)

    override val onUnmeteredNetworkFlow: StateFlow<Boolean> = MutableStateFlow(true)

    override val onLocalNetworkFlow: StateFlow<Boolean> = MutableStateFlow(true)
}

/**
 * Fallback auth-state flow pinned to [AuthState.Authenticated], keeping [SyncEngine]'s auth gate
 * open by default. Unit tests that don't exercise session-lapse gating need no change; production
 * always wires the live [com.calypsan.listenup.client.domain.repository.AuthSession.authState].
 */
private val AlwaysAuthenticatedAuthState: StateFlow<AuthState> =
    MutableStateFlow(AuthState.Authenticated(UserId("engine-default"), SessionId("engine-default")))
