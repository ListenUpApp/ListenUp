package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.api.sync.SyncPayload
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.sync.AccessFilteredSyncHandler
import com.calypsan.listenup.client.data.sync.ClientSyncDomainRegistry
import com.calypsan.listenup.client.data.sync.FromZeroPull
import com.calypsan.listenup.client.data.sync.SyncDomainHandler
import com.calypsan.listenup.client.data.sync.TargetedFetch
import com.calypsan.listenup.client.data.sync.UnreturnedRowPruner
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.KSerializer

private val logger = KotlinLogging.logger {}

/**
 * The one [SyncDomainHandler] implementation: interprets a [MirroredDomain]
 * descriptor against the engine's existing runtime contract. Policy decisions
 * (conflict guards, delete routing, digest posture) live here, written once;
 * the descriptor's [MirrorApply] contains only the domain's Room mapping.
 *
 * Self-registers in [ClientSyncDomainRegistry] at construction, exactly like the
 * hand-written handlers it replaces.
 */
internal open class ComposedSyncDomainHandler<T : SyncPayload>(
    private val domain: MirroredDomain<T>,
    private val transactionRunner: TransactionRunner,
    registry: ClientSyncDomainRegistry,
    private val inFlightOutbox: OutboxInFlightQuery = NoOutboxInFlight,
) : SyncDomainHandler<T>,
    UnreturnedRowPruner {
    override val domainName: String = domain.key.name
    override val payloadSerializer: KSerializer<T> = domain.key.serializer

    // A digest-participating domain self-heals a failed apply on the next reconcile; an OptOut
    // domain (positions) has no such backstop, so its cursor must never advance past a failed item.
    override val hasDigestBackstop: Boolean = domain.digest is DigestParticipation.Full

    override fun syncId(item: T): String = domain.syncIdOf(item)

    override suspend fun refetchForOutboxKey(outboxKey: String): TargetedFetch? =
        when (val keying = domain.outboxKeying) {
            null -> TargetedFetch.ByIds([outboxKey])
            else -> keying.refetchFor(outboxKey)
        }

    override suspend fun discardUnacknowledged(outboxKey: String) {
        val discard = domain.outboxKeying?.discardUnacknowledged ?: return
        // One transaction, so an edit queued since the heal began can't slip between the check and the discard.
        transactionRunner.atomically {
            if (!inFlightOutbox.isQueued(domainName, outboxKey)) discard(outboxKey)
        }
    }

    init {
        registry.register(this)
    }

    override suspend fun onEvent(event: SyncEvent<T>): AppResult<Unit> =
        transactionRunner.applyEventAtomically(domainName, event.id, logger) {
            if (isStale(event.id, event.revision)) {
                logger.debug { "[$domainName] skipping stale inbound rev=${event.revision} for ${event.id}" }
                return@applyEventAtomically
            }
            when (event) {
                is SyncEvent.Created -> {
                    applyInbound(event.id, event.payload)
                }

                is SyncEvent.Updated -> {
                    applyInbound(event.id, event.payload)
                }

                is SyncEvent.Deleted -> {
                    if (heldBackTombstone(event.id, event.revision)) return@applyEventAtomically
                    when (val deletes = domain.deletes) {
                        is DeleteSemantics.SoftDelete -> {
                            deletes.tombstoneById(event.id, event.occurredAt, event.revision)
                        }

                        is DeleteSemantics.CatchUpOnly -> {
                            logger.debug {
                                "[$domainName] Deleted for ${event.id} deferred to catch-up: ${deletes.reason}"
                            }
                        }
                    }
                }
            }
        }

    override suspend fun onCatchUpItem(
        item: T,
        isTombstone: Boolean,
    ): AppResult<Unit> =
        transactionRunner.applyEventAtomically(domainName, syncId(item), logger) {
            if (isStale(syncId(item), item.revision)) {
                logger.debug { "[$domainName] skipping stale catch-up item ${syncId(item)}" }
                return@applyEventAtomically
            }
            if (isTombstone) {
                if (!heldBackTombstone(syncId(item), item.revision)) domain.apply.tombstoneFromItem(item)
            } else {
                applyInbound(syncId(item), item)
            }
        }

    override suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>>? =
        when (val digest = domain.digest) {
            is DigestParticipation.Full -> digest.rows(maxRevision)
            is DigestParticipation.OptOut -> null
        }

    override suspend fun localLiveCount(): Int? =
        when (val digest = domain.digest) {
            is DigestParticipation.Full -> null
            is DigestParticipation.OptOut -> digest.liveCount()
        }

    override suspend fun pruneUnreturned(
        pull: FromZeroPull.Complete,
        now: Long,
    ) {
        val evict = domain.evictById
        val digest = domain.digest
        if (evict == null || digest !is DigestParticipation.Full) {
            logger.warn { "[$domainName] cannot remove rows the server no longer has" }
            return
        }
        // One transaction, so a local write queued between the check and the tombstone cannot slip through.
        val evicted =
            transactionRunner.atomically {
                val doomed =
                    digest.rows(pull.throughRevision).filter { [id, revision] ->
                        revision > 0 && id !in pull.liveIds && !inFlightOutbox.isQueued(domainName, id)
                    }
                doomed.forEach { [id, revision] -> evict(id, now, revision) }
                doomed.size
            }
        if (evicted > 0) logger.info { "[$domainName] removed $evicted rows the server no longer has" }
    }

    /**
     * The single anti-flicker shield point for both firehose echoes and catch-up snapshots. When a local
     * edit for this entity is still in flight (a queued, non-dead-letter outbox op, looked up under every
     * outbox key the domain's [OutboxKeying] derives from [payload], else under the wire [id]), the inbound
     * server state is shielded: its authoritative post-edit form arrives via that op's own echo once
     * it drains, so applying this (possibly stale) snapshot now would only flicker the optimistic
     * local edit. Once the op drains (success → removed; or dead-letter → no longer counted), the
     * next inbound apply proceeds and the entity converges.
     */
    private suspend fun applyInbound(
        id: String,
        payload: T,
    ) {
        val outboxKeys = domain.outboxKeying?.keysOf(payload) ?: setOf(id)
        if (outboxKeys.any { inFlightOutbox.isQueued(domainName, it) }) {
            logger.debug { "[$domainName] shielding apply for $id — local edit in flight, deferring to its own echo" }
            return
        }
        applyConflictGuarded(payload)
    }

    /**
     * Holds back a tombstone for [id] while a local edit is in flight, in a domain that asked for it: see
     * [OutboxKeying.holdBackTombstone]. False when the tombstone should apply.
     */
    private suspend fun heldBackTombstone(
        id: String,
        revision: Long,
    ): Boolean {
        val holdBack = domain.outboxKeying?.holdBackTombstone ?: return false
        if (!inFlightOutbox.isQueued(domainName, id)) return false
        logger.debug { "[$domainName] holding back the tombstone for $id at rev=$revision — local edit in flight" }
        holdBack(id, revision)
        return true
    }

    private suspend fun applyConflictGuarded(payload: T) {
        when (val conflict = domain.conflict) {
            is ConflictPolicy.ServerWins,
            is ConflictPolicy.AppendOnly,
            -> {
                domain.apply.upsert(payload)
            }

            is ConflictPolicy.NewerWins -> {
                val existing = conflict.existingStamp(payload)
                if (existing != null && existing >= conflict.incomingStamp(payload)) {
                    conflict.onSuperseded(payload)
                    return
                }
                domain.apply.upsert(payload)
            }
        }
    }

    /** True when the local row's revision is strictly ahead of [incoming] — see [RevisionGuard]. */
    private suspend fun isStale(
        syncId: String,
        incoming: Long,
    ): Boolean {
        val guard = domain.conflict.revisionGuard ?: return false
        val local = guard.localRevision(syncId) ?: return false
        return local > incoming
    }
}

/**
 * The [RevisionGuard] a policy carries, or null for policies that don't compare
 * revisions ([ConflictPolicy.AppendOnly] is insert-if-absent; [ConflictPolicy.NewerWins]
 * carries its own timestamp guard).
 */
private val <T : Any> ConflictPolicy<T>.revisionGuard: RevisionGuard?
    get() =
        when (this) {
            is ConflictPolicy.ServerWins -> revisionGuard
            is ConflictPolicy.AppendOnly, is ConflictPolicy.NewerWins -> null
        }

/**
 * Access-gated variant: additionally implements [AccessFilteredSyncHandler] by
 * delegating to the descriptor's [AccessGate], so the registry's
 * `accessFilteredHandlers()` discovery keeps working unchanged.
 */
internal class AccessFilteredComposedSyncDomainHandler<T : SyncPayload>(
    domain: MirroredDomain<T>,
    private val gate: AccessGate,
    transactionRunner: TransactionRunner,
    registry: ClientSyncDomainRegistry,
    inFlightOutbox: OutboxInFlightQuery = NoOutboxInFlight,
    private val hasQueuedOpIn: suspend (domainName: String) -> Boolean = { false },
) : ComposedSyncDomainHandler<T>(domain, transactionRunner, registry, inFlightOutbox),
    AccessFilteredSyncHandler {
    override val deltaPolicy: AccessDeltaPolicy = gate.delta

    override suspend fun localLiveIds(): Set<String> = gate.liveIds().toSet()

    override suspend fun pruneTo(
        accessibleIds: Set<String>,
        now: Long,
    ) {
        // Diff and chunk here (not in the gate): a `NOT IN (huge set)` would breach SQLite's
        // bind-variable ceiling for an append-forever domain like activities and throw, silently
        // failing the prune. Computing the doomed set in Kotlin and tombstoning it in bounded
        // chunks keeps the security-critical eviction correct at any cardinality.
        val doomed = gate.liveIds() - accessibleIds - sparedUnacknowledgedIds()
        prune(doomed, now)
    }

    override suspend fun pruneWithin(
        candidateIds: Set<String>,
        accessibleIds: Set<String>,
        now: Long,
    ) {
        // Doomed = candidates that are still live locally but did NOT come back accessible. The
        // intersection with the candidate set is the substrate protection: a live row outside the
        // scope is never a candidate, so a scoped delta can never tombstone it. Same Kotlin-side
        // diff + bounded chunking as pruneTo, so the bind-variable ceiling stays closed.
        val doomed = (candidateIds intersect gate.liveIds().toSet()) - accessibleIds - sparedUnacknowledgedIds()
        prune(doomed, now)
    }

    private suspend fun prune(
        doomed: Collection<String>,
        now: Long,
    ) {
        for (chunk in doomed.chunked(SQLITE_IN_CHUNK)) {
            gate.tombstoneByIds(chunk, now)
            gate.afterPrune(chunk)
        }
    }

    /**
     * Unacknowledged (revision-0) rows to leave alone: while this domain still has a dispatchable op
     * queued, such a row is an optimistic add whose echo has not arrived, and tombstoning it would
     * make it vanish and reappear. Once the queue is empty (drained or dead-lettered) nothing is
     * spared, so a refused add's leftover stub is still cleaned up.
     */
    private suspend fun sparedUnacknowledgedIds(): Set<String> =
        if (hasQueuedOpIn(domainName)) gate.unacknowledgedIds().toSet() else emptySet()
}

/**
 * Compile a descriptor into the runtime handler the engine speaks. [inFlightOutbox] backs the
 * anti-flicker shield — production wires [com.calypsan.listenup.client.data.sync.PendingOperationQueue.hasQueuedOpFor];
 * domains/tests with no outbox interplay take the [NoOutboxInFlight] no-op default.
 */
internal fun <T : SyncPayload> MirroredDomain<T>.toHandler(
    transactionRunner: TransactionRunner,
    registry: ClientSyncDomainRegistry,
    inFlightOutbox: OutboxInFlightQuery = NoOutboxInFlight,
    hasQueuedOpIn: suspend (domainName: String) -> Boolean = { false },
): SyncDomainHandler<T> =
    when (val gate = accessGate) {
        null -> {
            ComposedSyncDomainHandler(
                domain = this,
                transactionRunner = transactionRunner,
                registry = registry,
                inFlightOutbox = inFlightOutbox,
            )
        }

        else -> {
            AccessFilteredComposedSyncDomainHandler(
                domain = this,
                gate = gate,
                transactionRunner = transactionRunner,
                registry = registry,
                inFlightOutbox = inFlightOutbox,
                hasQueuedOpIn = hasQueuedOpIn,
            )
        }
    }
