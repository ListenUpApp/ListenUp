package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.CollectionError
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.ShelfError
import com.calypsan.listenup.api.error.UnexpectedClientError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.PassThroughTransactionRunner
import com.calypsan.listenup.client.data.local.db.PendingHealEntity
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Entity
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.sync.domains.CreateDependency
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OpOn
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val logger = KotlinLogging.logger {}

internal const val MAX_RETRYABLE_ATTEMPTS = 5

/**
 * The `failureCount` of an op set aside with the create it waited for, when the server refused that create. Such an
 * op's `lastError` holds the create's `clientOpId`. It is past [MAX_RETRYABLE_ATTEMPTS], so nothing that looks for
 * queued ops finds it, and far past any count an op can reach by failing, so the dead-letter queries can tell it
 * apart. It comes back when the create is retried and goes when the create goes.
 */
internal const val SET_ASIDE: Int = Int.MAX_VALUE

/** Dead letters older than this are GC'd at the start of each drain wave. */
internal const val DEAD_LETTER_RETENTION_MILLIS: Long = 30L * 24 * 60 * 60 * 1000

/**
 * What a single [PendingOperationQueue.drain] wave produced. The engine reads it to decide
 * whether another wave right away would get further — `drain()` is one-wave-only and never loops
 * internally. When to try a failed op again is [PendingOperationQueue.observeNextRetry]'s answer.
 *
 * The distinction is the durability contract's core: budget (the [MAX_RETRYABLE_ATTEMPTS]
 * ceiling) is spent only when the SERVER ANSWERED. A failure where the server never
 * rendered a verdict (unreachable, or an idempotent lost-response) is *parked*, not
 * *burned* — it keeps its `failureCount` and re-sends the instant reachability returns.
 *
 * @property sent count of ops successfully ack'd by the server in this wave
 * @property retryableFailures count of ops the server ANSWERED with a retryable failure
 *   (5xx): `failureCount` incremented if the attempt was due, dead-lettered after
 *   [MAX_RETRYABLE_ATTEMPTS]. The op waits as [RetrySchedule] says before its next attempt.
 * @property parkedFailures count of ops with NO server verdict (transport unreachable, or
 *   an idempotent-channel lost-response): `failureCount` UNCHANGED, still dispatchable. The
 *   engine does NOT busy-loop these on a timer — it parks them and lets the connection/reachability
 *   edge re-drive drain when the server is back.
 * @property terminalFailures count of ops given up: they failed non-retryably, or spent their last
 *   attempt (flagged past [MAX_RETRYABLE_ATTEMPTS] and will not be retried)
 * @property remainingDispatchable count of ops still within retry budget after this
 *   wave — includes ops held back by per-entity FIFO (a second op queued behind
 *   one just sent), this wave's own retryable failures, AND this wave's parked
 *   failures (all still eligible, just not yet re-sent). The engine uses this to
 *   decide whether looping `drain()` again immediately would make further progress.
 * @property sentEntities the `(domainName, entityId)` of every op that SENT (and was
 *   therefore deleted) this wave. The engine targeted-reconciles these after the wave so a
 *   server echo the entity-level anti-flicker shield dropped WHILE the op was in flight lands
 *   promptly — closing the "incomplete optimistic write stays stale until the next digest"
 *   gap (e.g. a new-by-name contributor with no local id). Empty on a wave that sent nothing.
 * @property heldBack count of queued ops that can't go because one they wait for is still queued after this wave
 *   (see [OutboxChannel.waitsForCreate] and [OutboxChannel.sentAfter]): the ops it held back, and every op behind
 *   one of those. Not failures: they are in [remainingDispatchable], but another wave can't send them until what
 *   they wait for goes, so they are no reason to start one.
 * @property dropped count of ops taken off the queue unsent, because the connected server supports nothing of them.
 *   Progress like a sent one: what was queued behind them can go.
 * @property waiting count of ops passed over because the wait after their last failure isn't over
 *   (see [RetrySchedule]). They are in [remainingDispatchable], and no reason to start another wave.
 */
internal data class DrainOutcome(
    val sent: Int,
    val retryableFailures: Int,
    val parkedFailures: Int,
    val terminalFailures: Int,
    val remainingDispatchable: Int,
    val sentEntities: List<SentEntityRef> = [],
    val heldBack: Int = 0,
    val dropped: Int = 0,
    val waiting: Int = 0,
) {
    /** True when this wave took at least one op out of the way of those behind it. */
    val madeProgress: Boolean get() = sent > 0 || dropped > 0 || terminalFailures > 0

    /** True when this wave parked at least one op (no server verdict) awaiting a reachability edge. */
    val hasParkedFailures: Boolean get() = parkedFailures > 0
}

/**
 * The identity of an op that SENT successfully in a drain wave — the `(domainName, entityId)`
 * pair the engine feeds to a targeted [CatchUp.fetchTransient] so the just-sent entity reconciles
 * to current server state (re-landing any echo the in-flight anti-flicker shield dropped). The
 * `entityId` is the op key the repository chose — a wire id for most domains (a book edit's
 * `bookId`), but a book id for a rating and a `"parent:child"` pair for a junction, whose wire ids
 * are opaque. [SyncDomainHandler.refetchForOutboxKey] turns it into a fetch the domain can serve.
 */
internal data class SentEntityRef(
    val domainName: String,
    val entityId: String,
)

/** What an op waits for: another op, for as long as that is queued, or the server's answer. */
private sealed interface Awaited {
    /** The connected server saying what it supports: see [FittedEdit.NotYet]. */
    data object ServerAnswer : Awaited

    /** The create queued on [domainName] under [entityId]. */
    data class Create(
        val domainName: String,
        val entityId: String,
    ) : Awaited

    /** Any of [ops] queued for [parentId] before the op that waits: see [OutboxChannel.sentAfter]. */
    data class Earlier(
        val ops: OpOn,
        val parentId: String,
    ) : Awaited

    /** Anything queued on [domainName] for [entityId] before the op that waits: see [CreateDependency.onEveryOp]. */
    data class EarlierOn(
        val domainName: String,
        val entityId: String,
    ) : Awaited
}

/** An op [entity] queued at [enqueuedAt] that a wave held back for [awaited]. */
private data class HeldOp(
    val entity: SentEntityRef,
    val enqueuedAt: Long,
    val awaited: Awaited,
)

/**
 * A heal owed to [entity], as stored by [PendingOperationQueue]: [requestId] names the request, so settling
 * it leaves alone a newer request for the same entity.
 */
internal data class PendingHeal(
    val entity: SentEntityRef,
    val requestId: String,
)

/**
 * How a failed send disposition affects the op's retry budget. The budget exists to eventually
 * quarantine a POISON op (a validation reject, a corrupt payload the server keeps refusing) — NOT
 * to punish an op for the network being down. So budget is spent only when the server answered.
 */
private enum class FailureDisposition {
    /**
     * No server verdict: the request never reached a responding server (unreachable), or was sent
     * on an idempotent channel with a lost response (safe to re-send). Park and retry when reachable —
     * do NOT burn budget.
     */
    Parked,

    /**
     * The server ANSWERED with a retryable failure (5xx). Burn one attempt, if it was due; quarantine after
     * [MAX_RETRYABLE_ATTEMPTS].
     */
    Burn,

    /** Non-retryable — the op can never succeed as-is. Dead-letter immediately. */
    Terminal,
}

/** A send that failed, and the `clientOpId`s of the ops [setAside] with it, which the wave must no longer send. */
private data class FailedSend(
    val disposition: FailureDisposition,
    val setAside: Set<String>,
)

/**
 * True for the failures [classifyFailure] parks as pre-send: the request never reached a responding server, so
 * it cannot have landed — an unreachable or timed-out connect, or an auth failure about the session rather than
 * about this op.
 */
private fun AppError.isPreSend(): Boolean =
    this is TransportError.NetworkUnavailable ||
        this is TransportError.Timeout ||
        (this is AuthError && isAboutTheSession())

/**
 * Splits [AuthError] by what the server judged. A session-level failure rejects the channel before the op is
 * looked at, so the op re-sends once the user is signed in again. Everything else is the server's verdict on the
 * request, and a verdict must dead-letter so the entity heals to server truth.
 *
 * Exhaustive on purpose: a new subtype does not compile until its disposition is chosen here.
 */
private fun AuthError.isAboutTheSession(): Boolean =
    when (this) {
        is AuthError.SessionExpired,
        is AuthError.SessionNotFound,
        is AuthError.InvalidRefreshToken,
        is AuthError.ServerInstanceChanged,
        is AuthError.CredentialsUnavailable,
        is AuthError.RateLimited,
        -> true

        is AuthError.InvalidCredentials,
        is AuthError.PermissionDenied,
        is AuthError.EmailAlreadyExists,
        is AuthError.RegistrationDisabled,
        is AuthError.SetupRequired,
        is AuthError.SetupAlreadyComplete,
        is AuthError.PendingApproval,
        is AuthError.AccountDenied,
        is AuthError.WeakPassword,
        is AuthError.RegistrationNotFound,
        is AuthError.DeviceSignInNotFound,
        is AuthError.ResetRequestNotFound,
        is AuthError.ResetNotApproved,
        is AuthError.ResetCodeIncorrect,
        is AuthError.ResetAttemptsExhausted,
        is AuthError.RootResetUnavailable,
        is AuthError.AssistantAccessOff,
        is AuthError.NotYourProfile,
        is AuthError.NoProfileOpen,
        -> false
    }

/**
 * True when a terminal failure proves that the op did NOT land: a 4xx or a typed domain error the server
 * returned, or [TransportError.ServerTooOld], for which nothing was sent. Every other transport failure that
 * reaches Terminal proves nothing: a lost response ([TransportError.OutcomeUnknown]) or an unparseable 2xx
 * ([TransportError.ContractMismatch], [TransportError.DataMalformed]) may well have been applied.
 */
private fun AppError.isRefusal(): Boolean =
    this !is TransportError || this is TransportError.Server4xx || this is TransportError.ServerTooOld

/** Whether the server refused because the user may not do it, which sending it again can't change. */
private fun AppError.isAboutPermission(): Boolean =
    this is AuthError.PermissionDenied || this is ReadingOrderError.Forbidden ||
        this is CollectionError.Forbidden || this is ShelfError.Forbidden

/**
 * Classify a drain failure against the budget contract. Unreachable failures ([TransportError.NetworkUnavailable],
 * [TransportError.Timeout] — post-B1 these are connect/pre-send only) never got a server verdict, so they park.
 * A session-level [AuthError] (one about the session, not the op) is op-independent and pre-delivery (401 at the RPC
 * handshake), so it parks too — never dead-letter a queued write on a transient token-refresh blip. Any other
 * [AuthError], such as [AuthError.PermissionDenied], is the server's verdict on the op and dead-letters. A
 * provably-sent-but-lost-response ([TransportError.OutcomeUnknown]) parks on a declared-idempotent channel
 * (safe to re-send) and dead-letters otherwise. A server-answered retryable failure (5xx) or a sanitized
 * escaped-exception fault ([InternalError], usually transient server trouble) burns budget. Everything
 * else non-retryable dead-letters immediately: a 4xx, a malformed answer, or a server too old for the op
 * ([TransportError.ServerTooOld]), which only the server's own answer on this connection says.
 */
private fun classifyFailure(
    error: AppError,
    domainName: String,
): FailureDisposition =
    when {
        // Unreachable, or op-independent + pre-delivery (the session lapsed/blipped): the op never reached
        // the server. Park so it re-sends the instant the server or session recovers instead of
        // dead-lettering the edit.
        error.isPreSend() -> {
            FailureDisposition.Parked
        }

        error is TransportError.OutcomeUnknown -> {
            if (OutboxChannels.isIdempotent(domainName)) FailureDisposition.Parked else FailureDisposition.Terminal
        }

        // A sanitized escaped-exception fault — the server's or the app's own — is usually transient (DB lock,
        // restart race), not poison: spend a bounded attempt rather than dead-lettering the user's edit at once.
        error is InternalError || error is UnexpectedClientError -> {
            FailureDisposition.Burn
        }

        error.isRetryable -> {
            FailureDisposition.Burn
        }

        else -> {
            FailureDisposition.Terminal
        }
    }

/**
 * Per-entity FIFO queue of local-first writes awaiting server replay.
 *
 * - [enqueue] records the op with a generated `clientOpId` and returns the id
 *   so the caller can correlate later echoes.
 * - [drain] dispatches one op per (domain, entityId) group via [PendingOperationSender]
 *   sequentially within a single call; cross-entity parallelism emerges across
 *   concurrent drain() schedulings, not within one. Per-entity FIFO is a two-part
 *   guarantee: [enqueue] bumps `enqueuedAt` strictly past any op already queued for
 *   the same entity so same-entity ops never tie at the source, and
 *   [PendingOperationV2Dao.nextDispatchable]'s window-function query breaks any
 *   remaining tie deterministically by `clientOpId` — neither depends on Mutex
 *   coordination or SQLite's undocumented bare-column `GROUP BY` tie-break.
 * - Across entities there is no order, with two exceptions. An op is held back while an earlier one that
 *   [OutboxChannel.sentAfter] puts ahead of it is still queued. And an op on a channel that declares
 *   [OutboxChannel.waitsForCreate] is held back while the create it names is still queued. If the server
 *   refuses that create, the op is [SET_ASIDE] with it: not queued, not a failure of its own, back in the
 *   queue when the create is retried, and gone when the create is dismissed or collected. The same goes for an op
 *   that [OutboxChannel.needsCreates] says replaces something with new entities, if any of their creates fails.
 * - [hasQueuedOpFor] is the anti-flicker shield's primitive: a still-dispatchable
 *   op for (domain, entity) means a local edit is in flight, so an inbound echo/
 *   catch-up for that entity is shielded rather than clobbering the optimistic state.
 * - Drain failures classify three ways ([classifyFailure]): a **server-answered
 *   retryable** failure (5xx) increments `failureCount`, makes the op wait longer each
 *   time ([RetrySchedule]) and dead-letters after [MAX_RETRYABLE_ATTEMPTS]; a **parked** failure (unreachable, or an idempotent
 *   lost-response) leaves `failureCount` untouched and stays dispatchable so an
 *   outage never silently exhausts the budget; a **non-retryable** failure leaps
 *   past [MAX_RETRYABLE_ATTEMPTS] so it never retries — becoming a **dead letter**.
 * - [drain] (and every observer above) is scoped to the active owner set by
 *   [clearForUserChange]: an orphaned op — one a just-signed-out user's in-flight
 *   write commits AFTER the sweep already ran — can never dispatch under a
 *   different signed-in user's session, no matter when it lands in the table.
 *
 * Terminal ops are dead letters: excluded from [observeQueueDepth] (the live,
 * dispatchable count), surfaced separately via [observeDeadLetterCount] and
 * [observeFailedOperations], manually re-armed via [retryOp] or dismissed via
 * [dismissOp], garbage-collected after [DEAD_LETTER_RETENTION_MILLIS] of
 * inactivity, and wiped along with the rest of the queue on user change via
 * [clearForUserChange].
 *
 * Drain is invoked by the engine on a coroutine — *not* a self-running loop.
 * The engine schedules drain on three signals: [observeEnqueueSignal] (a new
 * op landed), connection state transitioning to [ConnectionState.Connected],
 * and a timer it runs for as long as [observeNextRetry] says.
 */
internal class PendingOperationQueue(
    private val dao: PendingOperationV2Dao,
    private val sender: PendingOperationSender,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val transactionRunner: TransactionRunner = PassThroughTransactionRunner,
    private val fitter: OutboxEditFitter = OutboxEditFitter { FittedEdit.Whole },
    private val retrySchedule: RetrySchedule = RetrySchedule(),
) {
    // Serializes drain() waves so the class is safe by construction against ANY caller —
    // concurrent drain() calls both reading nextDispatchable() before either deletes its
    // dispatched row would double-send. See [drain]'s KDoc.
    private val drainMutex = Mutex()

    // The engine subscribes to this counter to schedule a drain whenever a new
    // op lands. A monotonic-counter StateFlow rather than a unit SharedFlow
    // because StateFlow's "new subscriber sees current value" semantics avoid
    // the subscriber-race window that loses signals on a fresh subscription —
    // the engine drops the initial value and reacts only to subsequent
    // increments, which the engine treats as "an op was enqueued since you
    // started listening."
    private val enqueueCounter = MutableStateFlow(0L)

    // The signed-in user [drain] is allowed to dispatch for, set by [clearForUserChange] — the
    // same call the engine already makes with the current user at start(). Kept as in-memory
    // state (not re-derived per call) so an orphaned op — one an in-flight `OfflineEditor.edit()`
    // from the just-signed-out user commits AFTER the sweep already ran (the enqueue-time owner
    // read races sign-out; see `OfflineEditor.edit`) — can never drain under the new user's
    // session, regardless of when it lands in the table. `null` means no owner has been
    // established yet (before the first [clearForUserChange]); dispatch proceeds unscoped, which
    // matches every pre-existing caller (tests, and any drain that could theoretically race ahead
    // of the engine's first `start()`).
    private val currentOwnerFlow = MutableStateFlow<String?>(null)

    // What has been edited since the last wave. A new edit of something is reason to try its waiting op at once: it
    // has to go first, and the person is right there.
    private val editedSinceLastWave = MutableStateFlow(emptySet<SentEntityRef>())

    /**
     * Monotonically increasing counter that ticks each time an op is enqueued.
     * The engine collects increments to schedule a drain so local-first writes
     * propagate without waiting for the next connection event. The initial
     * value is unspecified; collectors should react to *changes* from whatever
     * they observe on first attach.
     */
    fun observeEnqueueSignal(): StateFlow<Long> = enqueueCounter.asStateFlow()

    /**
     * Tick the enqueue signal so the engine schedules a drain wave. The caller-driven
     * counterpart to [enqueue]'s built-in tick: a transactional enqueue (`signal = false`)
     * defers the tick to its enclosing caller so the signal fires only AFTER the transaction
     * commits — otherwise a drain collector wakes on a signal, reads pre-commit WAL state that
     * doesn't yet see the new row, finds nothing, and strands the op until the next unrelated
     * trigger (see [OfflineEditor.edit]).
     */
    fun signalEnqueued() {
        enqueueCounter.update { it + 1 }
    }

    // Set by every wave, under the drain lock, so the last value is about the queue as the last wave left it.
    // A SharedFlow and not a StateFlow: the same wait twice in a row is two waits, not one.
    private val nextRetry = MutableSharedFlow<Duration?>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * After every wave, how long until the next op that failed is due for another attempt; null when none is waiting
     * for that. The engine drains again once it has passed. Ops the server has never answered don't count: they wait
     * for it to be reachable, not for time to pass. One that was due and got no answer this time is due again in
     * [RETRY_AFTER_NO_ANSWER].
     */
    fun observeNextRetry(): Flow<Duration?> = nextRetry.asSharedFlow()

    // Conflated: several edits refused in one wave are refused for the same reason, and that is worth saying once.
    private val permissionRefusals = Channel<AppError>(Channel.CONFLATED)

    /**
     * The server's own words each time it gave up an edit because the user may not make it. What this device believed
     * they may do is out of date then: see [PermissionRefusalWatcher], its one collector.
     */
    fun observePermissionRefusals(): Flow<AppError> = permissionRefusals.receiveAsFlow()

    // Ticks once per heal request so the engine sweeps the owed heals promptly. The heals themselves live in
    // Room (see [requestHeal]); this counter only wakes the sweep, and StateFlow's replay-on-subscribe makes
    // the engine sweep once on start — which is what runs a heal a killed process left owed.
    private val healSignal = MutableStateFlow(0L)

    /**
     * Ticks whenever an entity is newly owed a heal, and replays its current value to a new collector so the
     * collector sweeps once on subscribing. The engine sweeps [pendingHeals] on each tick.
     *
     * When an op dead-letters (the server rejected it) or is dismissed, the optimistic Room edit it carried
     * was never accepted by the server — yet its (id, revision) is unchanged, so the digest matches,
     * catch-up (revision > cursor) skips it, and no firehose echo ever arrives. Nothing in the convergence
     * machinery repairs a content-only divergence (DRIFT-1); only a re-fetch of server truth by id does.
     */
    fun observeHealSignal(): StateFlow<Long> = healSignal.asStateFlow()

    /**
     * Every heal still owed — including any a previous process requested and was killed before running.
     * The engine heals each under its catch-up lock, gated on the entity having no remaining dispatchable
     * op (see [hasQueuedOpFor]) so an in-flight edit is never clobbered, then [settleHeal]s it.
     */
    suspend fun pendingHeals(): List<PendingHeal> =
        dao.pendingHeals().map { PendingHeal(SentEntityRef(it.domainName, it.entityId), it.requestId) }

    /**
     * Marks [heal] done. A request for the same entity made after [heal] was read is kept, so it runs too.
     */
    suspend fun settleHeal(heal: PendingHeal) {
        dao.settleHeal(heal.entity.domainName, heal.entity.entityId, heal.requestId)
    }

    // Stored in the caller's transaction, so the heal commits with the write that owes it or not at all.
    private suspend fun requestHeal(
        domainName: String,
        entityId: String,
    ) {
        dao.requestHeal(PendingHealEntity(domainName, entityId, requestId = Uuid.random().toString()))
    }

    /**
     * Enqueue a new op on [channel]. Returns its generated `clientOpId`. `check`s [op] is one of
     * [OutboxChannel.ops] — the single validation choke point ensuring a queued op can never drift
     * from what the channel declared.
     *
     * @param coalesce When true, deletes any op for the same
     *   (channel, entityId, op) slot before inserting, a given-up one included — so rapid successive writes for one
     *   entity collapse to the latest snapshot instead of piling up. Valid only for domains where
     *   the payload is a last-write-wins snapshot of current state (e.g. playback positions);
     *   event/entity-PATCH domains keep the default `false` so every op is replayed. The
     *   delete and the insert commit together through [TransactionRunner], so a failure between
     *   them rolls the delete back rather than dropping the user's queued write with no trace and
     *   no retry. Racing a concurrent drain remains benign (Room `@Update`/`@Delete` on an
     *   already-removed row is a silent no-op).
     * @param signal When true (the default), ticks the enqueue signal immediately after inserting
     *   the row. Callers that enqueue INSIDE a write transaction pass `false` and tick via
     *   [signalEnqueued] once the transaction commits — the row write stays inside the transaction
     *   for atomicity, but the drain signal must not fire against pre-commit state where the row is
     *   not yet visible to another connection's reader.
     * @param inSequence When true, stamps the op later than every op already queued on [channel] and on the channels
     *   whose ops it waits for ([OutboxChannel.sequencedWith]), not only the entity's own, so ops for different
     *   entities go out in the order they were queued even when one instant queued them all. For writes whose order the server turns into data, such as books appended to a list.
     */
    @IgnorableReturnValue
    suspend fun enqueue(
        channel: OutboxChannel<*>,
        entityId: String,
        op: OpKind,
        payload: String,
        ownerUserId: String,
        coalesce: Boolean = false,
        signal: Boolean = true,
        inSequence: Boolean = false,
    ): String {
        check(op in channel.ops) {
            "op $op is not declared by outbox channel '${channel.name}' (declared: ${channel.ops})"
        }
        val opId = Uuid.random().toString()
        val requestedAt = nowMillis()
        // The coalescing delete and its replacement insert are ONE logical write. A failure
        // between them (cancellation, disk error) would drop the user's queued write entirely,
        // with no trace and no retry. Room's nested transactions mean this composes correctly
        // under an outer atomically { } — the `signal = false` callers enqueue from inside one.
        transactionRunner.atomically {
            if (coalesce) {
                dao.deleteOpsInSlot(channel.name, entityId, op.wire)
            }
            val lastEnqueuedAt =
                if (inSequence) {
                    channel.sequencedWith.mapNotNull { dao.maxEnqueuedAtIn(it) }.maxOrNull()
                } else {
                    dao.maxEnqueuedAtFor(channel.name, entityId)
                }
            // Bump strictly past any op already queued for this entity so two ops for the same
            // entity never tie on enqueuedAt, even when enqueued in the same clock millisecond
            // (fast double-actions, batch paths). Makes per-entity FIFO hold by construction at
            // the source, ahead of nextDispatchable()'s own clientOpId tie-break.
            val enqueuedAt = if (lastEnqueuedAt != null) maxOf(requestedAt, lastEnqueuedAt + 1) else requestedAt
            dao.insert(
                PendingOperationV2Entity(
                    clientOpId = opId,
                    domainName = channel.name,
                    entityId = entityId,
                    opType = op.wire,
                    payload = payload,
                    enqueuedAt = enqueuedAt,
                    lastAttemptAt = null,
                    failureCount = 0,
                    lastError = null,
                    ownerUserId = ownerUserId,
                ),
            )
        }
        editedSinceLastWave.update { it + SentEntityRef(channel.name, entityId) }
        // Outside the transaction on purpose: the drain signal must fire only after the row is
        // committed and visible to another connection's reader (see the `signal` param KDoc).
        if (signal) {
            enqueueCounter.update { it + 1 }
        }
        return opId
    }

    /** The payload of the newest op still queued for ([channel], [entityId], [op]), or null when none is. */
    suspend fun queuedPayload(
        channel: OutboxChannel<*>,
        entityId: String,
        op: OpKind,
    ): String? = dao.latestQueuedPayload(channel.name, entityId, op.wire)

    /**
     * The payload of the op a `coalesce = true` [enqueue] into ([channel], [entityId], [op]) would replace, a
     * given-up one included, or null when there is none — so a caller can carry forward what the superseded
     * snapshot held and the new one cannot.
     */
    suspend fun payloadToReplace(
        channel: OutboxChannel<*>,
        entityId: String,
        op: OpKind,
    ): String? =
        dao.latestQueuedPayload(
            domainName = channel.name,
            entityId = entityId,
            opType = op.wire,
            maxAttempts = SET_ASIDE,
        )

    /**
     * Takes back the [op] for ([channel], [entityId]) if the server never accepted it, running [alongside]
     * in the same transaction as the removal. Runs under the drain lock, so no send of that op can be in
     * flight while this decides: the answer is a fact about the queue, never a guess.
     *
     * "May have landed" is the row's sticky `mayHaveLanded` flag, not `lastAttemptAt`: a pre-send failure
     * (unreachable, timeout, auth) stamps an attempt but never reached the server, so it stays withdrawable.
     *
     * - [UnsentCancel.Cancelled]: every such op was still dispatchable, or [SET_ASIDE] unsent, and none may have
     *   landed; they are gone and [alongside] ran.
     * - [UnsentCancel.DeadLettered]: the server refused it (a dead letter that can't have landed); the dead
     *   letter is withdrawn and [alongside] ran.
     * - [UnsentCancel.Attempted]: one may have reached the server without a verdict — it may have landed,
     *   so nothing is touched and [alongside] does not run.
     * - [UnsentCancel.NotQueued]: none is queued — it was sent and acknowledged.
     *
     * Ops set aside with a create that is taken back go with it: nothing is left that could bring them back.
     *
     * A throwing [alongside] rolls the removal back with it and propagates.
     */
    suspend fun cancelUnsent(
        channel: OutboxChannel<*>,
        entityId: String,
        op: OpKind,
        alongside: suspend () -> Unit,
    ): UnsentCancel =
        drainMutex.withLock {
            transactionRunner.atomically {
                val inSlot = dao.opsInSlot(channel.name, entityId, op.wire)
                when {
                    inSlot.isEmpty() -> {
                        UnsentCancel.NotQueued
                    }

                    inSlot.any { it.mayHaveLanded } -> {
                        UnsentCancel.Attempted
                    }

                    else -> {
                        inSlot.forEach { taken ->
                            dao.delete(taken.clientOpId)
                            dao.deleteSetAsideWith(taken.clientOpId)
                        }
                        alongside()
                        if (inSlot.any { it.failureCount > MAX_RETRYABLE_ATTEMPTS && it.failureCount != SET_ASIDE }) {
                            UnsentCancel.DeadLettered
                        } else {
                            UnsentCancel.Cancelled
                        }
                    }
                }
            }
        }

    /**
     * Queues the delete of [entityId] on [channel], running [alongside] in the same transaction, and withdraws
     * what it makes pointless: the entity's other ops, and every op waiting on its create
     * ([OutboxChannel.waitsForCreate]), dead letters included. Nothing keeps ops of different entities in order,
     * so one of those still being retried would reach the server after the delete and be refused, and the user
     * told about a change to something they deleted. One that may already have landed can go too: the server's
     * delete takes what belongs to the entity with it.
     *
     * The create decides what the server is told:
     * - it is a dead letter that can't have landed: it is withdrawn too and no delete is queued, because the server
     *   has answered that it doesn't have the entity;
     * - it may have landed and is still queued: it stays, ahead of the delete. Deleting first would succeed for
     *   want of anything to delete, and a create still on its way would then bring the entity back;
     * - otherwise the delete goes alone. A create still queued is withdrawn, but the delete goes all the same: the
     *   app may have died between sending it and recording that. So deleting an entity the server never had must
     *   count as success on a channel that uses this.
     *
     * Nothing is queued or withdrawn when [alongside] answers false: the entity has gone while this waited.
     *
     * Runs under the drain lock, as [cancelUnsent] does, so no op it judges is being sent. It therefore waits for
     * a drain in progress, and must not be called from inside a transaction: a drain takes the two in this order.
     */
    suspend fun enqueueDelete(
        channel: OutboxChannel<*>,
        entityId: String,
        payload: String,
        ownerUserId: String,
        alongside: suspend () -> Boolean,
    ) {
        drainMutex.withLock {
            transactionRunner.atomically {
                if (!alongside()) return@atomically
                val own = everyOpIn(channel, ownerUserId).filter { it.entityId == entityId }
                val waiting =
                    OutboxChannels.waitingOn(channel.name).flatMap { dependent ->
                        everyOpIn(dependent, ownerUserId).filter { dependent.awaitedCreateId(it.payload) == entityId }
                    }
                val creates = own.filter { it.opType == OpKind.Create.wire }
                val resent = creates.filter { it.mayHaveLanded && it.failureCount <= MAX_RETRYABLE_ATTEMPTS }
                (own - resent.toSet() + waiting).forEach { dao.delete(it.clientOpId) }
                if (creates.isEmpty() ||
                    creates.any { it.mayHaveLanded || it.failureCount <= MAX_RETRYABLE_ATTEMPTS }
                ) {
                    enqueue(
                        channel = channel,
                        entityId = entityId,
                        op = OpKind.Delete,
                        payload = payload,
                        ownerUserId = ownerUserId,
                        signal = false,
                        inSequence = true,
                    )
                }
            }
        }
        signalEnqueued()
    }

    /**
     * Drops every [op] for [entityId] on [channel], dead letters included, telling the server nothing. Only from the
     * `alongside` of [enqueueDelete], which holds the drain lock: none of them is then on its way.
     */
    suspend fun withdraw(
        channel: OutboxChannel<*>,
        entityId: String,
        op: OpKind,
    ) = dao.opsInSlot(channel.name, entityId, op.wire).forEach { dao.delete(it.clientOpId) }

    /** Every op [ownerUserId] has on [channel], dead letters included. */
    private suspend fun everyOpIn(
        channel: OutboxChannel<*>,
        ownerUserId: String,
    ): List<PendingOperationV2Entity> = dao.queuedOpsIn(channel.name, ownerUserId, maxAttempts = Int.MAX_VALUE)

    /**
     * True when a still-dispatchable local op is queued for (domainName, entityId).
     *
     * This is the anti-flicker shield's one primitive: entity-level and clientOpId-independent.
     * When an inbound firehose echo or catch-up item arrives for an entity whose local edit is still
     * in flight, the apply is shielded so the optimistic state is not clobbered by a (possibly
     * stale) server snapshot — the authoritative state arrives via the edit's own echo once it
     * drains. Dead-lettered ops do NOT count as in-flight, so a permanently-failed edit lets the
     * entity converge to server truth — via the dead-letter heal (see [pendingHeals]), which
     * this same predicate gates so an in-flight sibling edit is never clobbered
     * (see [PendingOperationV2Dao.hasQueuedOp]).
     */
    suspend fun hasQueuedOpFor(
        domainName: String,
        entityId: String,
    ): Boolean = dao.hasQueuedOp(domainName, entityId, ownerUserId = currentOwnerFlow.value)

    /**
     * Whether [domainName] has any still-dispatchable op queued, for any entity. The access prune uses
     * it to spare optimistic revision-0 rows while their add is in flight; dead letters do not count,
     * so the prune resumes cleaning a refused add's leftover stub.
     */
    suspend fun hasQueuedOpIn(domainName: String): Boolean =
        dao.hasQueuedOpInDomain(domainName, ownerUserId = currentOwnerFlow.value)

    /**
     * Dispatch the earliest-enqueued op per (domain, entityId) group currently
     * available; each result mutates the row in place (delete on success; on
     * failure, [classifyFailure] decides whether to burn budget, park, or dead-letter).
     *
     * Within a single drain() call, dispatch is sequential — one op at a time.
     * Per-entity FIFO is enforced by the SQL filter (one earliest op per
     * group), not by intra-call concurrency. Cross-entity parallelism emerges
     * across concurrent drain() schedulings: rows for different entities are
     * independent and the SQL filter never picks the same row twice.
     *
     * The whole body runs under [drainMutex], so `drain()` is safe by construction
     * against ANY caller — concurrent calls serialize rather than both reading
     * [PendingOperationV2Dao.nextDispatchable] before either deletes its dispatched
     * row (which would double-send). Callers do not need an external lock.
     *
     * One call = one wave. Caller schedules subsequent waves; drain() does not
     * loop. Returns a [DrainOutcome] so the engine can decide whether another wave
     * would get further, and sets [observeNextRetry].
     *
     * An op whose wait after its last failure isn't over is passed over, and those behind it in its entity's queue
     * with it: it is still queued, so whatever waits for it keeps waiting. With [ignoringWaits], for when there is
     * reason to think that the server is well again, such an op is tried all the same, and so is one whose entity has
     * been edited since the last wave; if that fails too, the attempt costs it nothing, so neither a connection that
     * comes and goes nor someone who goes on editing can use up an op's attempts.
     *
     * Each wave first GCs dead letters older than [DEAD_LETTER_RETENTION_MILLIS]
     * (age-based cleanup of terminally-failed ops), then dispatches — the two sets
     * are disjoint (`failureCount > maxAttempts` vs `<=`), so GC never races dispatch.
     *
     * An op that waits for another entity's create ([OutboxChannel.waitsForCreate]) is skipped, its budget
     * untouched, while that create is queued, and so is one that [OutboxChannel.sentAfter] puts behind an earlier
     * op still queued. This is asked as the op's turn comes, not when the wave is read, so an op that goes through
     * earlier in the wave lets those behind it follow at once, and one that fails keeps them back. Once one op has
     * been held for something, the rest of the wave waits for it too, or they would overtake the first.
     * An op the connected server may be too old for is held the same way until that server has said what it supports.
     *
     * A [PendingOperationSender] that throws instead of returning
     * [AppResult.Failure] is treated as a transient (retryable) failure — never a
     * reason to abort the wave, and never an instant dead-letter. A raw-proxy
     * transport fault escapes as an untyped throwable; terminally quarantining it
     * on the first throw would permanently lose a queued offline write. The op is
     * retried (bounded by [MAX_RETRYABLE_ATTEMPTS]) and the loop continues.
     */
    suspend fun drain(ignoringWaits: Boolean = false): DrainOutcome =
        drainMutex.withLock {
            val owner = currentOwnerFlow.value
            collectDeadLetters(cutoffMillis = nowMillis() - DEAD_LETTER_RETENTION_MILLIS)
            val startedAt = nowMillis()
            val justEdited = editedSinceLastWave.getAndUpdate { emptySet() }
            val [waiting, ops] =
                dao.nextDispatchable(ownerUserId = owner).partition { op ->
                    val isTriedEarly = ignoringWaits || SentEntityRef(op.domainName, op.entityId) in justEdited
                    !isTriedEarly && retrySchedule.waitLeft(op, startedAt) > Duration.ZERO
                }
            var sent = 0
            var dropped = 0
            val failures = mutableMapOf<String, FailureDisposition>()
            val sentEntities = mutableListOf<SentEntityRef>()
            val held = mutableListOf<HeldOp>()
            val heldFor = mutableSetOf<Awaited>()
            val setAside = mutableSetOf<String>()
            for (entity in ops) {
                val awaits = awaitedBy(entity)
                if (entity.clientOpId in setAside || isDismissed(entity, awaits) || lacksNeeded(entity)) continue
                val op = entity.toDomain()
                val overtakes =
                    firstStillQueued(
                        awaits = awaits,
                        known = heldFor,
                        before = entity.enqueuedAt,
                        owner = owner,
                    )
                val fit = if (overtakes == null) fitted(op) else FittedEdit.NotYet
                val awaited = overtakes ?: Awaited.ServerAnswer.takeIf { fit == FittedEdit.NotYet }
                if (awaited != null) {
                    heldFor += awaited
                    held += HeldOp(SentEntityRef(entity.domainName, entity.entityId), entity.enqueuedAt, awaited)
                    continue
                }
                val reduced = fit as? FittedEdit.Reduced
                if (reduced != null && reduced.payload == null) {
                    logger.info { "Dropped op ${op.clientOpId} (${op.domainName}): the server supports none of it" }
                    finish(op, needsReread = reduced.needsReread)
                    dropped++
                    continue
                }
                val failed = trySending(entity, op.copy(payload = reduced?.payload ?: op.payload))
                if (failed == null) {
                    finish(op, needsReread = reduced?.needsReread == true)
                    sent++
                    sentEntities += SentEntityRef(op.domainName, op.entityId)
                } else {
                    failures[op.clientOpId] = failed.disposition
                    setAside += failed.setAside
                }
            }
            val burned = failures.filterValues { it == FailureDisposition.Burn }.keys
            val parked = failures.filterValues { it == FailureDisposition.Parked }.keys
            announceNextRetry(waiting.map { it.clientOpId } + burned, unanswered = parked)
            DrainOutcome(
                sent = sent,
                retryableFailures = burned.size,
                parkedFailures = parked.size,
                terminalFailures = failures.count { it.value == FailureDisposition.Terminal },
                remainingDispatchable = dao.countDispatchable(ownerUserId = owner),
                sentEntities = sentEntities,
                heldBack = countHeldBack(held, owner),
                dropped = dropped,
                waiting = waiting.size,
            )
        }

    /** Says how long until the first of [clientOpIds] or [unanswered], which the server didn't answer, is due. */
    private suspend fun announceNextRetry(
        clientOpIds: List<String>,
        unanswered: Set<String>,
    ) {
        val now = nowMillis()
        val waits = clientOpIds.mapNotNull { dao.get(it) }.map { retrySchedule.waitLeft(it, now) }
        val waitsUnanswered =
            unanswered
                .mapNotNull { dao.get(it) }
                .filter { it.failureCount > 0 }
                .map { op -> retrySchedule.waitLeft(op, now).takeIf { it > Duration.ZERO } ?: RETRY_AFTER_NO_ANSWER }
        val _ = nextRetry.tryEmit((waits + waitsUnanswered).minOrNull())
    }

    /**
     * Sends [op], the row [entity] as the server can take it. Returns what became of it if it failed, null if it was sent.
     *
     * A thrown sender exception is a TRANSIENT (retryable) failure, never an instant terminal dead-letter. A raw-proxy
     * transport fault — a dead RpcClient after the self-hosted server restarts, a dropped WebSocket — escapes as an
     * untyped throwable that ErrorMapper misclassifies as non-retryable, permanently losing a queued position/edit on
     * the first blip (a "never lose the user's position" violation). Treating a throw as retryable keeps the op queued
     * to retry once the connection heals (the firehose reconnect invalidates the dead proxy); a genuinely buggy sender
     * burns the bounded retry budget and then dead-letters — the same bounded-waste tradeoff a permanently-corrupt
     * payload already accepts.
     */
    private suspend fun trySending(
        entity: PendingOperationV2Entity,
        op: PendingOperation,
    ): FailedSend? {
        val result =
            try {
                sender.send(op)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Sender threw for op ${op.clientOpId} (${op.domainName}); retrying as transient" }
                return burnAttempt(entity, lastError = e::class.simpleName ?: "SenderException")
            }
        return (result as? AppResult.Failure)?.let { recordFailure(entity, op, it.error) }
    }

    /** Keeps what the server's [error] for [op] means for its row, [entity]: see [FailureDisposition]. */
    private suspend fun recordFailure(
        entity: PendingOperationV2Entity,
        op: PendingOperation,
        error: AppError,
    ): FailedSend {
        val disposition = classifyFailure(error, op.domainName)
        return when (disposition) {
            FailureDisposition.Parked -> {
                // No server verdict (unreachable, or idempotent lost-response): record the attempt for
                // diagnostics but KEEP failureCount, so an outage can never silently exhaust an op's budget. It
                // stays dispatchable and re-sends on the next reachability edge. An op the server failed earlier keeps
                // the time of that failure too: its wait counts from there, and must not start over.
                dao.update(
                    entity.copy(
                        lastAttemptAt = if (entity.failureCount == 0) nowMillis() else entity.lastAttemptAt,
                        lastError = error.code,
                        mayHaveLanded = entity.mayHaveLanded || !(error.isPreSend() || error.isRefusal()),
                    ),
                )
                logger.warn {
                    "Pending op ${op.clientOpId} parked (no server verdict): ${error.code} " +
                        "(count=${entity.failureCount}, unburned)"
                }
                FailedSend(disposition, setAside = emptySet())
            }

            FailureDisposition.Burn -> {
                // Server ANSWERED with a retryable failure (5xx): spend one attempt. A persistently-5xx-ing op
                // quarantines after MAX; a transient one costs ≤MAX.
                logger.warn {
                    "Pending op ${op.clientOpId} failed (server-answered retryable): ${error.code} " +
                        "(count before=${entity.failureCount})"
                }
                burnAttempt(entity, lastError = error.code)
            }

            FailureDisposition.Terminal -> {
                // Non-retryable: leap past MAX so the SQL filter never picks it up again.
                logger.warn { "Pending op ${op.clientOpId} dead-lettered (non-retryable): ${error.code}" }
                val setAside =
                    recordFailedAttempt(
                        entity = entity,
                        failureCount = MAX_RETRYABLE_ATTEMPTS + 1,
                        lastError = error.code,
                        mayHaveLanded =
                            !provesNeverLanded(entity, error) && (entity.mayHaveLanded || !error.isRefusal()),
                    )
                if (error.isAboutPermission()) {
                    val _ = permissionRefusals.trySend(error)
                }
                FailedSend(disposition, setAside)
            }
        }
    }

    /**
     * Spends one of [entity]'s attempts on [lastError]. One made before the op was due is recorded but not spent, and
     * the wait goes on as it was: see [drain]. Either way nothing says that the request didn't land. The last attempt
     * makes the failure a [FailureDisposition.Terminal] one, so the ops behind it go now.
     */
    private suspend fun burnAttempt(
        entity: PendingOperationV2Entity,
        lastError: String,
    ): FailedSend {
        if (retrySchedule.waitLeft(entity, nowMillis()) > Duration.ZERO) {
            dao.update(entity.copy(lastError = lastError, mayHaveLanded = true))
            return FailedSend(FailureDisposition.Burn, setAside = emptySet())
        }
        val failureCount = entity.failureCount + 1
        val setAside =
            recordFailedAttempt(
                entity = entity,
                failureCount = failureCount,
                lastError = lastError,
                mayHaveLanded = true,
            )
        val isGivenUp = failureCount > MAX_RETRYABLE_ATTEMPTS
        return FailedSend(if (isGivenUp) FailureDisposition.Terminal else FailureDisposition.Burn, setAside)
    }

    /** What is left of [op] for the connected server. One that can't be judged goes whole, as the user made it. */
    private suspend fun fitted(op: PendingOperation): FittedEdit =
        try {
            fitter.fit(op)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Couldn't fit op ${op.clientOpId} (${op.domainName}) to the server; sending it whole" }
            FittedEdit.Whole
        }

    /**
     * Takes [op] off the queue, and stores the heal owed when this device [needsReread] of what the server has. A heal
     * the entity owed already had to wait for [op], so it is asked for again.
     */
    private suspend fun finish(
        op: PendingOperation,
        needsReread: Boolean,
    ) {
        transactionRunner.atomically {
            dao.delete(op.clientOpId)
            if (needsReread) requestHeal(op.domainName, op.entityId)
        }
        if (needsReread || dao.owesHeal(op.domainName, op.entityId)) healSignal.update { it + 1 }
    }

    /**
     * How many queued ops still can't go: the [held] ones and every op behind them in their entity's queue. Each
     * thing waited for is asked about again, because one sent after the op it held back leaves that op free to go
     * next wave.
     */
    private suspend fun countHeldBack(
        held: List<HeldOp>,
        owner: String?,
    ): Int {
        // A wave goes oldest first, so what held the first op of a group back is ahead of the others too.
        val waiting =
            held
                .groupBy { it.awaited }
                .filter { [awaited, ops] -> isQueued(awaited, before = ops.first().enqueuedAt, owner = owner) }
                .values
                .flatten()
                .mapTo(mutableSetOf()) { it.entity }
        return waiting
            .map { it.domainName }
            .distinct()
            .sumOf { domain ->
                dao.queuedOpsIn(domain, owner).count { SentEntityRef(it.domainName, it.entityId) in waiting }
            }
    }

    /** Whether [error] says that no attempt of the create [op] ever landed: see [OutboxChannel.createNeverLanded]. */
    private fun provesNeverLanded(
        op: PendingOperationV2Entity,
        error: AppError,
    ): Boolean =
        op.opType == OpKind.Create.wire && OutboxChannels.named(op.domainName)?.run { createNeverLanded(error) } == true

    /** Everything [op] must not overtake, queued or not. */
    private fun awaitedBy(op: PendingOperationV2Entity): List<Awaited> {
        val channel = OutboxChannels.named(op.domainName) ?: return []
        val needed = neededBy(op)
        val dependency = channel.waitsForCreate ?: return needed
        val parentId = channel.awaitedCreateId(op.payload) ?: return needed
        val goFirst =
            channel.sentAfter.entries
                .firstOrNull { it.key.wire == op.opType }
                ?.value
                .orEmpty()
        val parent = dependency.channel.name
        return buildList {
            add(Awaited.Create(parent, parentId))
            if (dependency.onEveryOp) add(Awaited.EarlierOn(parent, parentId))
            goFirst.mapTo(this) { Awaited.Earlier(ops = it, parentId = parentId) }
            addAll(needed)
        }
    }

    /** The creates [op] must never be sent without: see [OutboxChannel.needsCreates]. */
    private fun neededBy(op: PendingOperationV2Entity): List<Awaited.Create> {
        val channel = OutboxChannels.named(op.domainName) ?: return []
        val needed = channel.needsCreates ?: return []
        return channel.neededCreateIds(op.payload).map { Awaited.Create(needed.channelName, it) }
    }

    /**
     * Whether a create that [op] needs is a dead letter. [op] is then [SET_ASIDE] with it, and its entity owed a heal,
     * which brings back what it took away on this device. Asked as the op's turn comes, so one that needs several
     * creates, and came back with one of them, finds the next.
     */
    private suspend fun lacksNeeded(op: PendingOperationV2Entity): Boolean {
        val failed =
            neededBy(op).firstNotNullOfOrNull { create ->
                dao
                    .opsInSlot(create.domainName, create.entityId, OpKind.Create.wire)
                    .firstOrNull { it.failureCount > MAX_RETRYABLE_ATTEMPTS }
            } ?: return false
        transactionRunner.atomically {
            dao.update(op.copy(failureCount = SET_ASIDE, lastError = failed.clientOpId))
            requestHeal(op.domainName, op.entityId)
        }
        healSignal.update { it + 1 }
        return true
    }

    /**
     * Deletes the dead letters last tried before [cutoffMillis]. What needs one of them goes too, as when it is
     * dismissed: with the create gone from the queue, it would look delivered.
     */
    private suspend fun collectDeadLetters(cutoffMillis: Long) {
        val expired =
            transactionRunner.atomically {
                val expired = dao.expiredDeadLetters(cutoffMillis)
                expired.forEach { dropOpsNeeding(it) }
                dao.gcDeadLetters(cutoffMillis)
                expired
            }
        if (expired.isNotEmpty()) healSignal.update { it + 1 }
    }

    /** Drops every op that needs the [dismissed] create, whatever state it is in, and owes each entity a heal. */
    private suspend fun dropOpsNeeding(dismissed: PendingOperationV2Entity) {
        if (dismissed.opType != OpKind.Create.wire) return
        OutboxChannels.needing(dismissed.domainName).forEach { channel ->
            everyOpIn(channel, dismissed.ownerUserId)
                .filter { dismissed.entityId in channel.neededCreateIds(it.payload) }
                .forEach { op ->
                    dao.delete(op.clientOpId)
                    requestHeal(op.domainName, op.entityId)
                }
        }
    }

    /**
     * Whether [op] has left the table since the wave read it: dismissing a create takes what waits for it along. Only
     * an op that [awaits] something can go that way.
     */
    private suspend fun isDismissed(
        op: PendingOperationV2Entity,
        awaits: List<Awaited>,
    ): Boolean = awaits.isNotEmpty() && dao.get(op.clientOpId) == null

    /**
     * The first of [awaits] that keeps back an op queued at [before], or null when it may go. What is [known] to be
     * queued is asked about first, so a long run of ops waiting for one thing doesn't read the queue for each.
     */
    private suspend fun firstStillQueued(
        awaits: List<Awaited>,
        known: Set<Awaited>,
        before: Long,
        owner: String?,
    ): Awaited? = awaits.firstOrNull { it in known } ?: awaits.firstOrNull { isQueued(it, before, owner) }

    /** Whether [awaited] still keeps back an op queued at [before]. */
    private suspend fun isQueued(
        awaited: Awaited,
        before: Long,
        owner: String?,
    ): Boolean =
        when (awaited) {
            Awaited.ServerAnswer -> {
                true
            }

            is Awaited.Create -> {
                dao
                    .opsInSlot(awaited.domainName, awaited.entityId, OpKind.Create.wire)
                    .any { it.failureCount <= MAX_RETRYABLE_ATTEMPTS && (owner == null || it.ownerUserId == owner) }
            }

            is Awaited.Earlier -> {
                val channel = OutboxChannels.named(awaited.ops.channelName)
                dao
                    .queuedPayloadsBefore(
                        domainName = awaited.ops.channelName,
                        opType = awaited.ops.op.wire,
                        before = before,
                        ownerUserId = owner,
                    ).any { channel?.awaitedCreateId(it) == awaited.parentId }
            }

            is Awaited.EarlierOn -> {
                dao.queuedOpsIn(awaited.domainName, owner).any {
                    it.entityId == awaited.entityId && it.enqueuedAt < before
                }
            }
        }

    /**
     * Records a failed attempt that spends budget, and owns the one transition into a dead letter.
     *
     * Once [failureCount] passes [MAX_RETRYABLE_ATTEMPTS] the op is dead-lettered, whichever path
     * got it there: a refusal, the last server-answered 5xx, or the last sender throw. Its
     * optimistic Room value is then a phantom at an unchanged `(id, revision)` that no reconcile,
     * catch-up or echo will repair, so a heal is stored with the update to re-fetch server truth (DRIFT-1).
     * Below the ceiling the op can still land, so the anti-flicker shield stays up and nothing heals.
     *
     * A dead letter that can't have landed also sets aside the ops waiting on it, in the same transaction (see
     * [setAsideOpsWaitingOn]). One that may have landed leaves them: the entity may well be there to take them.
     *
     * @return the `clientOpId`s set aside, which the wave must no longer send.
     */
    private suspend fun recordFailedAttempt(
        entity: PendingOperationV2Entity,
        failureCount: Int,
        lastError: String,
        mayHaveLanded: Boolean,
    ): Set<String> {
        val deadLettered = failureCount > MAX_RETRYABLE_ATTEMPTS
        val setAside =
            transactionRunner.atomically {
                dao.update(
                    entity.copy(
                        failureCount = failureCount,
                        lastAttemptAt = nowMillis(),
                        lastError = lastError,
                        mayHaveLanded = mayHaveLanded,
                    ),
                )
                if (deadLettered) requestHealsOf(entity)
                if (deadLettered && !mayHaveLanded) setAsideOpsWaitingOn(entity) else emptySet()
            }
        if (deadLettered) healSignal.update { it + 1 }
        return setAside
    }

    /**
     * Owes a heal to the entity of the dead letter [op]. A delete also took off this device what belongs to the
     * entity in the domains that wait for its create, so those are owed one too, under the entity's own id.
     */
    private suspend fun requestHealsOf(op: PendingOperationV2Entity) {
        requestHealOf(op)
        if (op.opType != OpKind.Delete.wire) return
        OutboxChannels.waitingOn(op.domainName).forEach { requestHeal(it.name, op.entityId) }
    }

    /** Owes a heal to what [op] itself changed: its entity, and rows of other domains it wrote to with it. */
    private suspend fun requestHealOf(op: PendingOperationV2Entity) {
        requestHeal(op.domainName, op.entityId)
        OutboxChannels
            .named(op.domainName)
            ?.alsoChanged(op.opType)
            .orEmpty()
            .forEach { requestHeal(it, op.entityId) }
    }

    /**
     * Takes every op that can only fail without [refused], a create refused or dismissed, out of the queue, owing each
     * entity a heal. They are [SET_ASIDE] rather than deleted: they hold work the user would expect Retry to send.
     *
     * Applies to a create on a channel others wait for ([OutboxChannel.waitsForCreate]); anything else sets
     * nothing aside. Both the ops waiting for it, directly or not, and the entity's own later ops go, such as a rename
     * queued behind the create: each would come back refused, and the user would be told once per op about one refusal.
     * The entity's own must go for another reason too: a heal leaves an entity alone while it has an op queued.
     *
     * If the user has dismissed the create there is nothing left to retry, so they are deleted.
     */
    private suspend fun setAsideOpsWaitingOn(refused: PendingOperationV2Entity): Set<String> {
        if (refused.opType != OpKind.Create.wire || OutboxChannels.waitingOn(refused.domainName).isEmpty()) {
            return emptySet()
        }
        val ownLater =
            dao.queuedOpsIn(refused.domainName, refused.ownerUserId).filter { it.entityId == refused.entityId }
        val isDismissed = dao.get(refused.clientOpId) == null
        return (ownLater + waitingFor(refused)).mapTo(mutableSetOf()) { op ->
            if (isDismissed) {
                dao.delete(op.clientOpId)
            } else {
                dao.update(op.copy(failureCount = SET_ASIDE, lastError = refused.clientOpId))
            }
            requestHeal(op.domainName, op.entityId)
            op.clientOpId
        }
    }

    /**
     * The queued ops waiting for the [create], and those waiting for one of these in turn: a mark waits for its part,
     * and the part for its order.
     */
    private suspend fun waitingFor(create: PendingOperationV2Entity): List<PendingOperationV2Entity> {
        val waiting =
            OutboxChannels.waitingOn(create.domainName).flatMap { channel ->
                dao
                    .queuedOpsIn(channel.name, create.ownerUserId)
                    .filter { channel.awaitedCreateId(it.payload) == create.entityId }
            }
        return waiting + waiting.filter { it.opType == OpKind.Create.wire }.flatMap { waitingFor(it) }
    }

    /**
     * Live count of ops still within retry budget. Engine forwards this to `SyncEngineState`.
     * `flatMapLatest` over [currentOwnerFlow] so a long-lived collector (the engine's
     * observer job survives user switches — see `SyncEngine.start`'s KDoc) re-scopes to the
     * new owner instead of staying pinned to whichever user was active when it first
     * subscribed.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeQueueDepth(): Flow<Int> = currentOwnerFlow.flatMapLatest { dao.observeQueueDepth(ownerUserId = it) }

    /**
     * Live count of dead letters (ops past [MAX_RETRYABLE_ATTEMPTS]). Engine forwards to
     * `SyncEngineState`. See [observeQueueDepth] for the owner re-scoping rationale.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeDeadLetterCount(): Flow<Int> =
        currentOwnerFlow.flatMapLatest { dao.observeDeadLetterCount(ownerUserId = it) }

    /**
     * Live snapshots of ops still within retry budget, oldest first. See [observeQueueDepth]
     * for the owner re-scoping rationale.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observePendingOperations(): Flow<List<PendingOperation>> =
        currentOwnerFlow
            .flatMapLatest { dao.observePending(ownerUserId = it) }
            .map { rows -> rows.map { it.toDomain() } }

    /**
     * Live snapshots of terminally failed ops (past [MAX_RETRYABLE_ATTEMPTS]), oldest first.
     * See [observeQueueDepth] for the owner re-scoping rationale.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeFailedOperations(): Flow<List<PendingOperation>> =
        currentOwnerFlow
            .flatMapLatest { dao.observeFailed(ownerUserId = it) }
            .map { rows -> rows.map { it.toDomain() } }

    /**
     * Re-arm a terminally failed op and tick the enqueue signal so the engine
     * schedules a drain wave (the same trigger a fresh [enqueue] uses). If the
     * op fails non-retryably again it returns to the terminal state. Ops [SET_ASIDE] with it are re-armed in the
     * same transaction, and wait for it as they did before.
     */
    suspend fun retryOp(clientOpId: String) {
        transactionRunner.atomically {
            dao.resetFailureCount(clientOpId)
            dao.rearmSetAsideWith(clientOpId)
        }
        enqueueCounter.update { it + 1 }
    }

    /**
     * Drop an op permanently and heal its entity. The optimistic local edit the op carried was
     * never confirmed by the server, and its unchanged `(id, revision)` means no reconcile,
     * catch-up, or firehose echo would repair it — so a heal is requested to
     * re-fetch current server truth over the abandoned local value (DRIFT-1), matching the
     * dead-letter path. The heal is stored with the deletion, so a killed process still owes it.
     * Ops [SET_ASIDE] with it are dropped too; their heals have been owed since the refusal. So are those waiting on
     * a create that Retry had put back in the queue, which nothing else would keep from being sent without it. Those
     * behind a create still in the dead letters stay: it may have landed. Dismissing an op still in the queue wakes
     * the drain, because what it held back is now free to go. An op that needs a dismissed create
     * ([OutboxChannel.needsCreates]) goes in every case: what it takes away would have nothing in its place.
     */
    suspend fun dismissOp(clientOpId: String) {
        val dismissed =
            transactionRunner.atomically {
                dao.get(clientOpId)?.also { op ->
                    dao.delete(clientOpId)
                    dao.deleteSetAsideWith(clientOpId)
                    dropOpsNeeding(op)
                    requestHealOf(op)
                    if (op.failureCount <= MAX_RETRYABLE_ATTEMPTS) {
                        val _ = setAsideOpsWaitingOn(op)
                    }
                }
            }
        if (dismissed == null) return
        healSignal.update { it + 1 }
        if (dismissed.failureCount <= MAX_RETRYABLE_ATTEMPTS) signalEnqueued()
    }

    /**
     * Wipe ops not owned by [currentUserId], then adopt them as [currentOwnerFlow] — the same
     * call already receives the exact value dispatch should scope to, at the exact point the
     * engine learns it (`SyncEngine.start`, before catch-up begins). Called when the signed-in
     * user differs from the one whose ops are queued. Same-user sign-out is a pause, not a clear.
     */
    suspend fun clearForUserChange(currentUserId: String) {
        dao.deleteAllExcept(currentUserId)
        currentOwnerFlow.value = currentUserId
    }

    private fun PendingOperationV2Entity.toDomain() =
        PendingOperation(
            clientOpId = clientOpId,
            domainName = domainName,
            entityId = entityId,
            opType = opType,
            payload = payload,
            enqueuedAt = enqueuedAt,
            failureCount = failureCount,
            ownerUserId = ownerUserId,
            lastError = lastError,
        )
}

/** What [PendingOperationQueue.cancelUnsent] found. */
internal enum class UnsentCancel {
    /** The op was queued and never reached the server; it is withdrawn. */
    Cancelled,

    /** The server refused the op, so it never landed; the dead letter is withdrawn. */
    DeadLettered,

    /** The op may have reached the server without a verdict, so it may have landed; left queued. */
    Attempted,

    /** No such op is queued: the server accepted it. */
    NotQueued,
}
