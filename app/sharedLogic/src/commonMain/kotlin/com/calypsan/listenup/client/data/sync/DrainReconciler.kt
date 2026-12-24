package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.sync.domains.RefreshedDomainRouter
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val logger = KotlinLogging.logger {}

/**
 * The outbox drain path's two "re-fetch current server truth for specific entities, by id" passes.
 *
 * Both run only AFTER [PendingOperationQueue.drain] has returned — [SyncEngine.runDrain] calls
 * [reconcileSentEntities] once the drain wave completes, and [SyncEngine]'s heal-drain collector
 * calls [healOwed] to run every heal a dead-lettered/dismissed op left owed — so neither ever holds
 * the queue's own drain mutex. Both serialize their server pull on the SAME [catchUpMutex] that [SyncEngine] uses for every
 * other cursor-advancing catch-up/reconcile, which is passed in (not owned here) so that single
 * serialization guarantee is preserved across the split. Extracted from [SyncEngine] to keep that
 * class focused on connection + orchestration lifecycle.
 */
internal class DrainReconciler(
    private val queue: PendingOperationQueue,
    private val registry: ClientSyncDomainRegistry,
    private val catchUp: CatchUp,
    private val catchUpMutex: Mutex,
    private val refreshedRouter: RefreshedDomainRouter = RefreshedDomainRouter([]),
) {
    /**
     * When to run [healOwed]: once on collection (the heal signal replays its current value) — which runs any
     * heal a killed process left owed — on every new heal request, and on each [connection] edge into
     * [ConnectionState.Connected], so a heal whose fetch failed offline runs once the server is back.
     * Conflated: every sweep reads all owed heals, so requests that land mid-sweep need only one more.
     */
    fun healSweepTriggers(connection: Flow<ConnectionState>): Flow<Unit> =
        merge(
            queue.observeHealSignal().map { },
            connection
                .map { it is ConnectionState.Connected }
                .distinctUntilChanged()
                .filter { it }
                .map { },
        ).conflate()

    /**
     * Run every heal [PendingOperationQueue] still owes, settling each one that ran — so a heal whose fetch
     * failed, or threw, stays owed for the next sweep. Never throws but for cancellation: it runs in the
     * engine's long-lived heal collector, where an uncaught throw would end every later heal (and on
     * Kotlin/Native the process).
     */
    suspend fun healOwed() {
        val owed =
            try {
                queue.pendingHeals()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "reading the owed heals failed; they stay owed for the next sweep" }
                return
            }
        val domainReads = mutableMapOf<String, AppResult<Set<String>>>()
        for (heal in owed) {
            try {
                if (healEntity(heal.entity, domainReads) == HealOutcome.Settled) queue.settleHeal(heal)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "heal of ${heal.entity} threw; it stays owed" }
            }
        }
    }

    /**
     * Re-fetch current server truth for [ref]'s entity and apply it over a never-accepted optimistic
     * edit (DRIFT-1). Triggered when an outbox op dead-lettered or was dismissed: the local row's
     * `(id, revision)` is unchanged, so no digest reconcile, `?since=` catch-up, or firehose echo repairs
     * a content-only divergence — only a targeted re-fetch does, translated from the op's key through
     * [SyncDomainHandler.refetchForOutboxKey] (skipped when the domain declares none can serve it). A re-read
     * by id, or of the whole domain, that comes back without the entity hands it to
     * [SyncDomainHandler.discardUnacknowledged]: the server never stored what the op wrote, so no fetched row will
     * replace it.
     * The equal-revision re-fetch applies through the normal `ServerWins` strict-`>` guard (equal
     * revisions are not stale), so no force override is needed.
     *
     * Gated on [PendingOperationQueue.hasQueuedOpFor] so a fresh in-flight edit for the same entity
     * is never clobbered. The heal stays owed then: that edit may not touch what this one has to put
     * back, and the queue asks for the sweep again once it has gone. A client-only channel (no mirrored handler)
     * heals through [refreshedRouter] — the refresh that reads that channel's writes back — and settles: the router's
     * refresh is best-effort and the next lifecycle edge re-runs it. Runs the fetch under [catchUpMutex] like every other server pull. Unlike
     * [reconcileSentEntities], this does NOT skip ungated (userScoped/global) domains: the server's
     * by-id read now serves the curation domains, which is exactly where this heal is needed.
     *
     * @param domainReads the [TargetedFetch.WholeDomain] reads this sweep has made, by domain, so that several
     *   heals in one domain share one. Each heal was owed before the sweep's first read, so that read already has the
     *   server's answer to the refused op. It can miss a newer edit of the same entity that was still queued at the
     *   read and sent before its heal's turn; that edit's echo, or the next digest, brings the row up to date.
     * @return [HealOutcome.StillOwed] when an edit is in the way or the fetch failed, so the heal must run again.
     */
    suspend fun healEntity(
        ref: SentEntityRef,
        domainReads: MutableMap<String, AppResult<Set<String>>> = mutableMapOf(),
    ): HealOutcome {
        if (queue.hasQueuedOpFor(ref.domainName, ref.entityId)) return HealOutcome.StillOwed
        val handler =
            registry.lookup(ref.domainName) ?: run {
                // A client-only channel has no mirrored handler; its heal is the refresh that reads it back.
                if (!refreshedRouter.healOutboxChannel(ref.domainName)) {
                    logger.debug {
                        "heal: '${ref.domainName}' has no sync handler or heal; skipping (client-only channel)"
                    }
                }
                return HealOutcome.Settled
            }

        val fetch =
            handler.refetchForOutboxKey(ref.entityId) ?: run {
                logger.debug { "heal: '${ref.domainName}' has no targeted fetch for ${ref.entityId}; discarding" }
                handler.discardUnacknowledged(ref.entityId)
                return HealOutcome.Settled
            }

        @Suppress("UNCHECKED_CAST")
        val typed = handler as SyncDomainHandler<Any>
        val result =
            if (fetch is TargetedFetch.WholeDomain) {
                domainReads.getOrPut(ref.domainName) { catchUpMutex.withLock { catchUp.fetchTransient(typed, fetch) } }
            } else {
                catchUpMutex.withLock { catchUp.fetchTransient(typed, fetch) }
            }
        return when (result) {
            is AppResult.Success -> {
                // A re-read that covers the entity came back without it: the server never stored what the op
                // wrote (a refused create under a client-minted id), so no fetched row can replace it.
                if (fetch.covers(ref.entityId) && ref.entityId !in result.data) {
                    handler.discardUnacknowledged(ref.entityId)
                }
                HealOutcome.Settled
            }

            is AppResult.Failure -> {
                logger.warn {
                    "heal fetch failed for '${ref.domainName}' entity ${ref.entityId}: ${result.error.code}; " +
                        "it stays owed until the next heal sweep"
                }
                HealOutcome.StillOwed
            }
        }
    }

    /**
     * Targeted-reconcile the entities an outbox drain wave just sent, so a server echo the in-flight
     * anti-flicker shield dropped lands promptly instead of waiting for the next lifecycle digest.
     *
     * Bounded to ONE targeted fetch per access-gated domain per wave: the sent refs are grouped by
     * domain, translated through [SyncDomainHandler.refetchForOutboxKey] (an op key is not always a wire
     * id), and fetched via the existing [CatchUp.fetchTransient] targeted path —
     * the same primitive the `AccessChanged` delta uses, so the fetch inherits the domain handler's
     * revision guard and in-flight shield. Two classes are skipped:
     *  - A client-only channel (`profile`/`preferences`) has no registered [SyncDomainHandler] — its
     *    inbound echo rides a different surface (the `public_profiles` mirror / `PreferencesChanged`).
     *  - A non-[AccessFilteredSyncHandler] domain (userScoped/global — positions, tags, series, …)
     *    can't be served by the server's access-filtered `pullByIds` (no wired driver), so a fetch
     *    would 500 and buy nothing; its echo converges via `?since=` catch-up / newer-wins instead.
     *    One that declares [TargetedFetch.WholeDomain] is not skipped: that fetch needs no driver.
     *
     * Runs under the shared [catchUpMutex] so it serializes with catch-up/reconcile paging (never
     * concurrent), and NOT under [PendingOperationQueue.drain]'s own mutex (already released by the
     * caller before this runs, since `queue.drain()` has returned) so there is no lock-order
     * inversion. Best-effort: a failed fetch logs and moves on — the digest reconcile is the
     * convergence backstop.
     */
    suspend fun reconcileSentEntities(sentEntities: List<SentEntityRef>) {
        if (sentEntities.isEmpty()) return
        for ([domainName, refs] in sentEntities.groupBy { it.domainName }) {
            val handler = registry.lookup(domainName)
            if (handler == null) {
                logger.debug {
                    "reconcile-on-drain: '$domainName' has no sync handler (client-only channel); skipping targeted fetch"
                }
                continue
            }
            // The targeted `?ids=` fetch is the read half of the scoped AccessChanged delta — an
            // access-gated-domain primitive. Only [AccessFilteredSyncHandler] domains (books,
            // collections, collection_books) can be served by the server's access-filtered
            // `pullByIds`; a userScoped/global domain has no server-side driver, so the fetch would
            // 500 (and buy nothing — those echoes self-heal via `?since=` catch-up / newer-wins).
            // Skip them: reconcile-on-drain is a promptness optimization, and the digest reconcile is
            // the convergence backstop.
            val fetches = refs.mapNotNull { handler.refetchForOutboxKey(it.entityId) }.merged()
            if (handler !is AccessFilteredSyncHandler && TargetedFetch.WholeDomain !in fetches) {
                logger.debug {
                    "reconcile-on-drain: '$domainName' is not access-gated; skipping targeted fetch " +
                        "(its echo converges via catch-up / newer-wins)"
                }
                continue
            }

            @Suppress("UNCHECKED_CAST")
            val typed = handler as SyncDomainHandler<Any>
            for (fetch in fetches) {
                val result = catchUpMutex.withLock { catchUp.fetchTransient(typed, fetch) }
                if (result is AppResult.Failure) {
                    logger.warn {
                        "reconcile-on-drain fetch failed for '$domainName' ($fetch): ${result.error.code}; " +
                            "digest reconcile is the backstop"
                    }
                }
            }
        }
    }
}

/** Whether this fetch would return the entity with wire id [entityId], if the server had it. */
private fun TargetedFetch.covers(entityId: String): Boolean =
    when (this) {
        is TargetedFetch.ByIds -> entityId in ids
        is TargetedFetch.WholeDomain -> true
        is TargetedFetch.ByCollectionIds, is TargetedFetch.ByBookIds -> false
    }

/**
 * One fetch per kind, its values de-duplicated — so a wave's refs cost one fetch per match column.
 * The `when` is exhaustive, so a new [TargetedFetch] variant fails to compile here rather than being
 * silently dropped. A whole-domain fetch covers all the others.
 */
private fun List<TargetedFetch>.merged(): List<TargetedFetch> {
    val ids = mutableListOf<String>()
    val collectionIds = mutableListOf<String>()
    val bookIds = mutableListOf<String>()
    for (fetch in this) {
        when (fetch) {
            is TargetedFetch.ByIds -> ids += fetch.ids
            is TargetedFetch.ByCollectionIds -> collectionIds += fetch.collectionIds
            is TargetedFetch.ByBookIds -> bookIds += fetch.bookIds
            is TargetedFetch.WholeDomain -> return [fetch]
        }
    }
    return listOfNotNull(
        ids.takeIf { it.isNotEmpty() }?.let { TargetedFetch.ByIds(it.distinct()) },
        collectionIds.takeIf { it.isNotEmpty() }?.let { TargetedFetch.ByCollectionIds(it.distinct()) },
        bookIds.takeIf { it.isNotEmpty() }?.let { TargetedFetch.ByBookIds(it.distinct()) },
    )
}

/** Whether a heal of one entity is done, or must run again on the next sweep. */
internal enum class HealOutcome {
    /** Server truth was applied, or nothing remains for a heal to do. */
    Settled,

    /** An edit is still queued, or the re-fetch failed; the entity still shows a value the server never accepted. */
    StillOwed,
}
