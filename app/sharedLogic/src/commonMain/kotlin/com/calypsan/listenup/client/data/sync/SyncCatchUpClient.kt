package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.sync.SyncPayload
import com.calypsan.listenup.api.sync.Tombstoned
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.suspendRunCatching
import io.github.oshai.kotlinlogging.KotlinLogging
import com.calypsan.listenup.api.SyncStreamService
import com.calypsan.listenup.api.sync.TargetedMatch
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.core.pullCatching
import com.calypsan.listenup.client.core.TypedAppErrorException
import com.calypsan.listenup.api.result.getOrElse
import com.calypsan.listenup.api.result.map

private val logger = KotlinLogging.logger {}

// Smaller pages trade a few more HTTP round-trips for a much lower peak heap: each page is decoded
// to a JsonElement tree AND a List<Payload> before it is applied, so a 500-book page is a large
// transient spike during onboarding. Stability over raw sync speed (a 1000-book initial population
// otherwise pushed the client to OOM).
private const val PAGE_LIMIT = 100

// Per-request cap on a targeted fetch — matches the server's MAX_TARGETED_IDS. A scope larger than
// this is chunked, never truncated: a truncated response would read to the client as "these ids are
// gone" and wrongly tombstone still-accessible rows.
private const val TARGETED_FETCH_LIMIT = 100

/**
 * Drives per-domain catch-up paging over [SyncStreamService.pullDomain].
 *
 * Iterates pages until `hasMore == false`, advancing the per-domain cursor in
 * [SyncCursorStore] after each page so a crash mid-pagination resumes from the
 * last drained page on next start. Tombstone routing (`isTombstone = true`) is
 * driven by the [Tombstoned] marker on the domain DTO — no per-domain switches.
 *
 * The flow is silent: no per-item progress events leak to UI. Only the cursor
 * advance is observable, and only via the cursor store's normal Room reactivity.
 *
 * Wire shape: the server hands back a [com.calypsan.listenup.api.sync.SyncPage] whose envelope is
 * typed and whose rows are encoded strings, decoded here by `toDecodedPage` with the handler's
 * payload serializer. The domain selects its serializer at runtime, so the association is pinned by
 * `SyncDomainRoundTripSpec` rather than by the compiler.
 *
 * Rides the same channel as the firehose ([RpcSyncStreamClient]) and drift detection
 * ([DomainDigestClient]): one socket, one connection-truth.
 */
internal class SyncCatchUpClient(
    private val channel: RpcChannel<SyncStreamService>,
    private val store: SyncCursorStore,
    private val transactionRunner: TransactionRunner,
    // Typed-failure forward to the connection-issue seam (spec §6.4). Defaults to a no-op so
    // fixtures that don't observe reporting need no change; production wires ConnectionHealthStore.
    private val reportConnectionIssue: (AppError) -> Unit = {},
    // Told when a catch-up fails for a domain with no digest backstop: nothing but the cursor can
    // redeliver its rows, so the live path must not step that cursor over the gap. No-op default,
    // same as above.
    private val onUnbackedDomainFailed: (domainName: String) -> Unit = {},
) : CatchUp {
    /** Drain catch-up for [handler]. Cursor advances incrementally per page. */
    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> =
        pageFrom(handler, startSince = store.getCursor(handler.domainName) ?: 0L)

    /**
     * Re-pull [handler]'s domain from `since = 0`, applying every item and advancing the
     * persisted cursor. Used by the reconciler to repair a domain whose digest diverged.
     *
     * Re-baselines the cursor from server truth via [SyncCursorStore.resetCursor], so a stale-high
     * local cursor is corrected DOWN to the server's actual max — the one sanctioned regression
     * (the incremental path in [catchUp] stays monotonic).
     */
    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> =
        pageFrom(handler, startSince = 0L, resetCursor = true)

    /**
     * [catchUpFromZero], noting every live id the pull returned and the revision it reached. A pull
     * that stopped early or met a row it could not decode reports [FromZeroPull.Incomplete].
     */
    override suspend fun <T : Any> catchUpFromZeroReporting(handler: SyncDomainHandler<T>): AppResult<FromZeroPull> {
        val pulled = PulledRows()
        return pageFrom(handler = handler, startSince = 0L, resetCursor = true, pulled = pulled).map { pulled.result() }
    }

    /**
     * Core paging loop shared by [catchUp] and [catchUpFromZero]. Pulls pages of [handler]'s
     * domain starting from [startSince], applies each item via [SyncDomainHandler.onCatchUpItem],
     * and advances the persisted cursor after each page. [resetCursor] forces each advance
     * (from-zero re-baseline) instead of the default monotonic advance (incremental catch-up).
     * [pulled], when given, notes what every page returned.
     */
    private suspend fun <T : Any> pageFrom(
        handler: SyncDomainHandler<T>,
        startSince: Long,
        resetCursor: Boolean = false,
        pulled: PulledRows? = null,
    ): AppResult<Unit> =
        pullCatching {
            var since = startSince
            while (true) {
                val page: DecodedPage<T> =
                    channel
                        .call(idempotent = true) { it.pullDomain(handler.domainName, since, PAGE_LIMIT) }
                        .getOrElse { error -> throw TypedAppErrorException(error) }
                        .toDecodedPage(handler.payloadSerializer)
                val outcome = applyPage(handler, page, since)
                pulled?.record(handler, page)
                if (outcome.failures > 0 && !handler.hasDigestBackstop) {
                    // Digest OPT-OUT domain (positions): the reconciler never re-pulls it, so the
                    // cursor is the ONLY redelivery path. Hold it at the last revision applied
                    // before the first failure — `pullSince(lastSafeRevision)` then redelivers the
                    // failed item on the next pass. Stop paging: advancing `since` past the hole to
                    // fetch the next page would strand the failed revision forever.
                    logger.warn {
                        "catchUp(${handler.domainName}): ${outcome.failures}/${page.rows.size} items failed; " +
                            "holding cursor at ${outcome.lastSafeRevision} " +
                            "(no digest backstop, cannot advance past a failed item)"
                    }
                    // Nothing applied on this page and no cursor yet: record nothing, so a failed first pull
                    // never reads as "a page applied". An existing cursor still holds, which keeps the hold.
                    if (outcome.lastSafeRevision > since || store.getCursor(handler.domainName) != null) {
                        advanceCursor(handler.domainName, outcome.lastSafeRevision, resetCursor)
                    }
                    break
                }
                if (outcome.failures > 0) {
                    // Digest-participating domain: the cursor still advances (idempotent upserts +
                    // the next reconcile re-pulls the drifted rows), but surface the loss rather than
                    // discarding it silently.
                    logger.warn {
                        "catchUp(${handler.domainName}): ${outcome.failures}/${page.rows.size} items failed to apply"
                    }
                }
                page.nextCursor?.let { nextCursor ->
                    advanceCursor(handler.domainName, nextCursor, resetCursor)
                    since = nextCursor
                }
                if (!page.hasMore) {
                    recordCompletedPull(handler.domainName, startSince)
                    pulled?.finish(throughRevision = since)
                    break
                }
                // hasMore == true but no cursor to advance to: `since` did not move, so a naive
                // while(true) would re-fetch this exact `?since=` page forever — holding catchUpMutex
                // and wedging every other catch-up/reconcile. Break on the contract violation and
                // surface it rather than spinning (Never Stranded: no unbounded loop against a
                // misbehaving server).
                if (page.nextCursor == null) {
                    logger.warn {
                        "catchUp(${handler.domainName}): server returned hasMore=true with nextCursor=null " +
                            "at since=$since; stopping to avoid an unbounded paging loop"
                    }
                    break
                }
            }
        }

    /**
     * What a from-zero pull has returned so far: the live ids of every decoded row, whether any row could
     * not be decoded, and — once the last page arrived — the revision the pull reached.
     */
    private class PulledRows {
        private val liveIds = mutableSetOf<String>()
        private var sawUndecodable = false
        private var throughRevision: Long? = null

        fun <T : Any> record(
            handler: SyncDomainHandler<T>,
            page: DecodedPage<T>,
        ) {
            for (row in page.rows) {
                when (row) {
                    is DecodedRow.Undecodable -> {
                        sawUndecodable = true
                    }

                    is DecodedRow.Decoded -> {
                        val isTombstone = (row.value as? Tombstoned)?.deletedAt != null
                        if (!isTombstone) liveIds += handler.syncId(row.value)
                    }
                }
            }
        }

        fun finish(throughRevision: Long) {
            this.throughRevision = throughRevision
        }

        fun result(): FromZeroPull {
            val through = throughRevision
            val accountedForEveryRow = through != null && !sawUndecodable
            return if (accountedForEveryRow) FromZeroPull.Complete(liveIds, through) else FromZeroPull.Incomplete
        }
    }

    /** The outcome of applying one catch-up page: how many items failed, and the highest revision applied before the first failure. */
    private data class PageApplyOutcome(
        val failures: Int,
        val lastSafeRevision: Long,
    )

    /**
     * Apply every item of [page] in ONE outer transaction. Each `handler.onCatchUpItem` still runs
     * its own `atomically {}` — those nest as savepoints, so per-item failures stay isolated, but
     * Room's invalidation tracker fires ONCE per page instead of once per row. On a fresh library
     * that turns ~1000 single-row commits (each re-running the whole-table observe query → the
     * onboarding GC storm) into a handful of page commits, and books still stream in page-by-page.
     *
     * Items arrive in ascending revision order (the server pages by `revision > since`), so
     * [PageApplyOutcome.lastSafeRevision] is the highest revision applied with no prior failure —
     * the exact watermark a digest OPT-OUT domain must hold at to guarantee redelivery.
     */
    private suspend fun <T : Any> applyPage(
        handler: SyncDomainHandler<T>,
        page: DecodedPage<T>,
        startSince: Long,
    ): PageApplyOutcome =
        transactionRunner.atomically {
            var failures = 0
            var lastSafeRevision = startSince
            for (row in page.rows) {
                when (row) {
                    // An undecodable row is functionally "apply did not happen": counting it as a
                    // failure is what makes the OptOut cursor hold below the hole (so pullSince
                    // redelivers it once the client understands it) and what makes a digest-backed
                    // domain report the loss instead of discarding it silently.
                    is DecodedRow.Undecodable -> {
                        failures++
                    }

                    is DecodedRow.Decoded -> {
                        val item = row.value
                        val isTomb = (item as? Tombstoned)?.deletedAt != null
                        if (handler.onCatchUpItem(item, isTomb) is AppResult.Failure) {
                            failures++
                        } else if (failures == 0) {
                            (item as? SyncPayload)?.let { payload -> lastSafeRevision = payload.revision }
                        }
                    }
                }
            }
            PageApplyOutcome(failures, lastSafeRevision)
        }

    /**
     * A pull of [domainName] from [startSince] ran to its last page. When it left no cursor (the domain was empty, so
     * the server sent no `nextCursor`), record one at [startSince] — 0 on a first pull — so "has a cursor" means "at
     * least one page applied, or an empty pull completed", for every domain. (A multi-page pull that fails on a later
     * page keeps the cursor its applied pages advanced: a cursor does not mean the whole pull completed.) Live frames only advance an existing cursor
     * ([SyncCursorStore.advanceFromLiveFrame]), so without this an empty domain could never gain one, and the roster
     * gate and the reconciler would wait on a pull that already happened. A failed pull never reaches here.
     *
     * Recording 0 is safe for the firehose resume: it seeds from [SyncCursorStore.highestCursor], a max over every
     * domain, and only reports a cursor stale below its replay buffer floor (`staleCursorFloor`). A signed-in reader
     * always has their own `public_profiles` row, so a 0 from an empty domain is never the seed on its own.
     */
    private suspend fun recordCompletedPull(
        domainName: String,
        startSince: Long,
    ) {
        if (store.getCursor(domainName) == null) store.setCursor(domainName, startSince)
    }

    /**
     * Advance the persisted cursor for [domainName] to [revision]. [resetCursor] forces the advance
     * (the from-zero re-baseline that may LOWER a stale-high value) instead of the default monotonic
     * advance used by incremental catch-up.
     */
    private suspend fun advanceCursor(
        domainName: String,
        revision: Long,
        resetCursor: Boolean,
    ) {
        if (resetCursor) store.resetCursor(domainName, revision) else store.setCursor(domainName, revision)
    }

    /**
     * Page [handler]'s access-filtered catch-up from cursor 0 WITHOUT advancing
     * [SyncCursorStore]. Each item is applied via [SyncDomainHandler.onCatchUpItem]
     * (accessible rows are upserted/refreshed; server-returned tombstones soft-delete),
     * and the non-tombstone ids are collected via [SyncDomainHandler.syncId] into the
     * returned set — the caller's current accessible id set for the `AccessChanged` reconcile.
     *
     * Deliberately copies [catchUp]'s paging loop minus the `store.setCursor(...)` call: the
     * persisted cursor must not move, because the live firehose/cursor path continues independently.
     */
    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> =
        pullCatching {
            val accessibleIds = mutableSetOf<String>()
            var since = 0L
            while (true) {
                val page: DecodedPage<T> =
                    channel
                        .call(idempotent = true) { it.pullDomain(handler.domainName, since, PAGE_LIMIT) }
                        .getOrElse { error -> throw TypedAppErrorException(error) }
                        .toDecodedPage(handler.payloadSerializer)
                val applyFailures =
                    transactionRunner.atomically {
                        page.decoded.count { item ->
                            val isTomb = (item as? Tombstoned)?.deletedAt != null
                            val failed = handler.onCatchUpItem(item, isTomb) is AppResult.Failure
                            if (!isTomb) accessibleIds += handler.syncId(item)
                            failed
                        }
                    }
                if (applyFailures > 0) {
                    logger.warn {
                        "${handler.domainName}: $applyFailures/${page.decoded.size} targeted rows failed to apply locally"
                    }
                }
                if (page.undecodableCount > 0) {
                    logger.warn {
                        "${handler.domainName}: ${page.undecodableCount}/${page.rows.size} targeted rows " +
                            "were undecodable and were skipped"
                    }
                }
                val next = page.nextCursor
                if (!page.hasMore) break
                // More pages promised but no cursor to reach them: asking again would fetch this page forever,
                // holding catchUpMutex. A failure, not a stop: callers remove the rows the returned ids leave out.
                since = next ?: throw TypedAppErrorException(endlessPaging(handler.domainName, since))
            }
            accessibleIds
        }

    /**
     * Targeted access-filtered fetch of just [fetch]'s ids WITHOUT advancing [SyncCursorStore] —
     * the read half of the scoped `AccessChanged` delta. Chunks the id set under
     * [TARGETED_FETCH_LIMIT] (the server's per-request cap) so a large scope never truncates,
     * applies each returned row via [SyncDomainHandler.onCatchUpItem] (inheriting the same
     * revision guard and in-flight shield as paged catch-up), and returns the non-tombstone ids that came
     * back — the still-accessible subset the caller diffs against to prune.
     */
    override suspend fun <T : Any> fetchTransient(
        handler: SyncDomainHandler<T>,
        fetch: TargetedFetch,
    ): AppResult<Set<String>> =
        when (fetch) {
            is TargetedFetch.ByIds -> fetchMatching(handler, TargetedMatch.ID, fetch.ids)
            is TargetedFetch.ByCollectionIds -> fetchMatching(handler, TargetedMatch.COLLECTION_ID, fetch.collectionIds)
            is TargetedFetch.ByBookIds -> fetchMatching(handler, TargetedMatch.BOOK_ID, fetch.bookIds)
            is TargetedFetch.WholeDomain -> catchUpTransient(handler)
        }

    private suspend fun <T : Any> fetchMatching(
        handler: SyncDomainHandler<T>,
        match: TargetedMatch,
        values: List<String>,
    ): AppResult<Set<String>> =
        pullCatching {
            val returnedIds = mutableSetOf<String>()
            for (chunk in values.distinct().chunked(TARGETED_FETCH_LIMIT)) {
                val page: DecodedPage<T> =
                    channel
                        .call(idempotent = true) { it.pullByIds(handler.domainName, match, chunk) }
                        .getOrElse { error -> throw TypedAppErrorException(error) }
                        .toDecodedPage(handler.payloadSerializer)
                val applyFailures =
                    transactionRunner.atomically {
                        page.decoded.count { item ->
                            val isTomb = (item as? Tombstoned)?.deletedAt != null
                            val failed = handler.onCatchUpItem(item, isTomb) is AppResult.Failure
                            if (!isTomb) returnedIds += handler.syncId(item)
                            failed
                        }
                    }
                if (applyFailures > 0) {
                    logger.warn {
                        "${handler.domainName}: $applyFailures/${page.decoded.size} targeted rows failed to apply locally"
                    }
                }
                if (page.undecodableCount > 0) {
                    logger.warn {
                        "${handler.domainName}: ${page.undecodableCount}/${page.rows.size} targeted rows " +
                            "were undecodable and were skipped"
                    }
                }
            }
            returnedIds
        }

    /**
     * Iterate every registered domain in [registry] and run [catchUp] on each,
     * in registration order. Per-domain failures are logged but do not abort
     * the loop — one slow domain shouldn't strand the rest.
     */
    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> =
        suspendRunCatching {
            for (domainName in registry.registeredDomains()) {
                val handler = registry.lookup(domainName) ?: continue

                @Suppress("UNCHECKED_CAST")
                val typed = handler as SyncDomainHandler<Any>
                val result = catchUp(typed)
                if (result is AppResult.Failure) {
                    logger.warn { "catchUp($domainName) failed: ${result.error.code}" }
                    reportConnectionIssue(result.error)
                    if (!typed.hasDigestBackstop) onUnbackedDomainFailed(domainName)
                }
            }
        }

    /** Server-side domain discovery — the live repository registry, over RPC. */
    override suspend fun domains(): AppResult<List<String>> = channel.call(idempotent = true) { it.listDomains() }
}

private fun endlessPaging(
    domainName: String,
    since: Long,
): AppError =
    TransportError.DataMalformed(detail = "pullDomain($domainName) returned hasMore with no nextCursor at since=$since")
