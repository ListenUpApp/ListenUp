package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.api.result.AppResult
import kotlinx.serialization.KSerializer

/**
 * Per-domain extension seam for the client sync engine.
 *
 * Implementations are Koin singletons with `createdAtStart = true`; each
 * self-registers in its `init` block via `ClientSyncDomainRegistry.register(this)`.
 * The engine never references concrete handlers — only this interface.
 *
 * Both methods return [AppResult] so domain failures surface as typed errors that
 * advance the engine's error metrics. Implementations must NOT throw — Konsist
 * pins this in [com.calypsan.listenup.konsist.SyncDomainHandlersUseAppResultRule].
 */
internal interface SyncDomainHandler<T : Any> {
    /** Domain name as it appears on the wire (e.g. `"tags"`, `"books"`). */
    val domainName: String

    /** kotlinx.serialization serializer for the domain's wire DTO [T]. */
    val payloadSerializer: KSerializer<T>

    /**
     * Whether a *failed* apply for this domain is later re-pulled by digest reconciliation.
     *
     * `true` (the default, and the case for every digest-participating domain): a missed or
     * failed apply self-heals — the next reconcile fingerprints the domain, detects the drift,
     * and re-pulls the row. The cursor-advance sites may therefore advance past a failed item
     * and let reconcile repair it.
     *
     * `false` (digest opt-out domains — `playback_positions`): the server digests by an identity
     * the client never stores, so the reconciler can only compare how many rows there are
     * ([localLiveCount]), which misses a row that is here but old. The per-domain cursor
     * is then the only sure redelivery mechanism, so the cursor-advance sites
     * ([SyncCatchUpClient], [SyncEventDispatcher]) must NOT step the cursor past a revision that
     * failed to apply — otherwise `pullSince(cursor)` can never redeliver it and the loss is
     * permanent. Compiled from the descriptor's `DigestParticipation`.
     */
    val hasDigestBackstop: Boolean
        get() = true

    /**
     * How many live rows this device has, for a domain that opts out of the digest: fewer than the server counts
     * means rows are missing. Null for every other domain, whose digest says more.
     */
    suspend fun localLiveCount(): Int? = null

    /**
     * The stable sync id for [item] — the same id used on the firehose envelope and as the local
     * row's identity: the payload's `id` field. For junctions and ratings it is opaque
     * (SERVER-SYNC-04) and encodes nothing, so it is not necessarily the key an outbox op is filed
     * under — see [refetchForOutboxKey] and the domain's `OutboxKeying`.
     *
     * Used by [CatchUp.catchUpTransient] to collect the accessible id set during the
     * `AccessChanged` reconcile, so it must line up with [AccessFilteredSyncHandler.localLiveIds]
     * for access-gated handlers.
     */
    fun syncId(item: T): String

    /**
     * The targeted fetch that re-reads current server truth for the entity behind an outbox op keyed
     * [outboxKey] — what reconcile-on-drain and the DRIFT-1 heal send. Defaults to reading the key as
     * a wire id; a domain whose ops are keyed otherwise (a rating by its book, a junction by its pair)
     * translates it, and returns null when no targeted fetch can serve the entity. Suspends so a domain can
     * read its own rows to decide what the key names.
     */
    suspend fun refetchForOutboxKey(outboxKey: String): TargetedFetch? = TargetedFetch.ByIds([outboxKey])

    /**
     * Undoes the optimistic local write behind an outbox op keyed [outboxKey] that was dead-lettered
     * or dismissed, when no re-read can heal it: [refetchForOutboxKey] is null, or its re-read by id
     * returned no live row for the key, so the server never stored what the op wrote. A no-op by default.
     */
    suspend fun discardUnacknowledged(outboxKey: String) {}

    /**
     * Apply a firehose-driven event.
     *
     * Anti-flicker is structural, not per-call: the engine's apply choke point shields an inbound
     * snapshot for an entity whose local edit is still in flight (a queued outbox op), so a stale
     * echo can never revert the optimistic state — the edit's own echo applies once it drains.
     * Implementations therefore apply the canonical server state unconditionally here.
     *
     * For [SyncEvent.Deleted] events the payload is absent; apply the tombstone
     * by id alone. For [SyncEvent.Created] / [SyncEvent.Updated] the payload is
     * the canonical server state.
     */
    suspend fun onEvent(event: SyncEvent<T>): AppResult<Unit>

    /**
     * Apply an item from REST catch-up paging. [isTombstone] is `true` when
     * `item` has `deletedAt != null`, signalling a soft-delete the client must
     * apply by id (the payload is canonical state, not deletion metadata).
     */
    suspend fun onCatchUpItem(
        item: T,
        isTombstone: Boolean,
    ): AppResult<Unit>

    /**
     * The domain's local `(id, revision)` rows with `revision <= maxRevision`, EXCLUDING
     * soft-deleted rows — the exact LIVE set the server's (tombstone-excluding) digest covers.
     * Used by the reconciler to fingerprint the domain and detect per-domain drift; the
     * tombstone exclusion is what lets a member who tombstoned a row locally converge (F1).
     *
     * Returns `null` for a domain that cannot be fingerprinted client-side (no local
     * `revision` column) — the reconciler skips such domains rather than re-pulling them
     * spuriously on every connect.
     */
    suspend fun localDigestRows(maxRevision: Long): List<Pair<String, Long>>?
}
