package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.api.sync.DomainDigest
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

private val logger = KotlinLogging.logger {}

/**
 * After each connect, fingerprints every registered domain at the global
 * [SyncCursorStore.highestCursor] and re-pulls (from zero) any domain whose digest diverges
 * from the server's — closing the firehose gap where a domain below the global floor was
 * delivered by neither catch-up nor the firehose.
 *
 * The cursor is captured once at the top of [reconcileAll] so every domain gets a stable,
 * identical comparison point regardless of live firehose events arriving concurrently. Digests
 * are compared in parallel (one small call per domain), but drifted domains are repaired one at a
 * time: each repair pages a whole domain, and decoding several domains' pages at once is the
 * peak-heap spike [SyncCatchUpClient]'s page size exists to avoid. Per-domain failures are logged
 * and skipped; reconciliation never throws into the engine or blocks the live stream.
 */
internal class SyncReconciler(
    private val registry: ClientSyncDomainRegistry,
    private val store: SyncCursorStore,
    private val digestClient: DomainDigestClient,
    private val catchUp: CatchUp,
    // Typed-failure forward to the connection-issue seam (spec §6.4). Defaults to a no-op so
    // fixtures that don't observe reporting need no change; production wires ConnectionHealthStore.
    private val reportConnectionIssue: (AppError) -> Unit = {},
) {
    // Set from the frame collector, read under the engine's paging lock: a thread-safe flag, not a plain var.
    private val unbackedRepullRequested = MutableStateFlow(false)

    /**
     * Per domain, how many of the server's rows were still missing after everything had been read again: rows this
     * version can't read, say. Being short of those is no reason to read it all once more, until [startOver].
     */
    private val outOfReach = mutableMapOf<String, Int>()

    /** Forgets what an earlier listener or server could not send. */
    fun startOver() = outOfReach.clear()

    /**
     * Asks the next [reconcileAll] to re-read every domain that has no digest from zero. Called when
     * the server reports data written without live events (an import): such a domain's cursor may
     * already be past those rows and nothing else would fetch them.
     */
    fun requestUnbackedRepull() {
        unbackedRepullRequested.value = true
    }

    /**
     * Reconcile all registered domains at the current [SyncCursorStore.highestCursor].
     * Returns immediately if no cursor has been stored yet (i.e. the client has never
     * completed any catch-up pass); a pending [requestUnbackedRepull] is kept for the next pass.
     */
    suspend fun reconcileAll() {
        val max = store.highestCursor() ?: return
        val handlers = registry.registeredDomains().mapNotNull { registry.lookup(it) }
        // Comparing is one small digest call per domain, so it runs in parallel; repairing pages a
        // whole domain, so it runs one at a time (see the class KDoc).
        val drifted =
            coroutineScope {
                handlers
                    .map { handler ->
                        @Suppress("UNCHECKED_CAST")
                        val typed = handler as SyncDomainHandler<Any>
                        async { typed.takeIf { hasDrifted(it, max) } }
                    }.awaitAll()
                    .filterNotNull()
            }
        for (handler in drifted) {
            try {
                repairDrift(handler)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger.warn(e) { "Repair failed for ${handler.domainName}; skipping" }
            }
        }
        if (unbackedRepullRequested.compareAndSet(expect = true, update = false)) {
            repullUnbacked(handlers)
        } else {
            repullMissing(handlers, max)
        }
    }

    /**
     * Reads every domain that has fewer live rows than the server, but no digest to say which, again from zero. The
     * comparison is the only state that matters: a re-read that was cut off is still short at the next pass, and one
     * that finished no longer is, but for what is [outOfReach].
     */
    private suspend fun repullMissing(
        handlers: List<SyncDomainHandler<*>>,
        max: Long,
    ) {
        for (handler in handlers) {
            val here = handler.localLiveCount() ?: continue
            val onServer = fetchDigest(handler.domainName, max)?.count ?: continue
            val missing = (onServer - here).coerceAtLeast(0)
            if (missing <= (outOfReach[handler.domainName] ?: 0)) {
                // What has come after all excuses no later loss.
                outOfReach[handler.domainName] = missing
                continue
            }
            logger.info { "${handler.domainName}: $here rows here, $onServer on the server; re-reading from 0" }
            if (repullFromZero(handler)) {
                outOfReach[handler.domainName] = (onServer - (handler.localLiveCount() ?: 0)).coerceAtLeast(0)
            }
        }
    }

    /**
     * Re-reads every digest-less domain from zero. The request was taken before the re-read so one
     * arriving meanwhile is not lost; it is put back unless every domain succeeded (including when
     * this is cancelled part-way), so the next pass retries.
     */
    private suspend fun repullUnbacked(handlers: List<SyncDomainHandler<*>>) {
        var allSucceeded = false
        try {
            allSucceeded =
                handlers.filter { !it.hasDigestBackstop }.fold(true) { ok, handler -> repullFromZero(handler) && ok }
        } finally {
            if (!allSucceeded) unbackedRepullRequested.value = true
        }
    }

    private suspend fun repullFromZero(handler: SyncDomainHandler<*>): Boolean {
        @Suppress("UNCHECKED_CAST")
        val typed = handler as SyncDomainHandler<Any>
        return try {
            catchUp.catchUpFromZero(typed) is AppResult.Success
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn(e) { "Unbacked re-read failed for ${typed.domainName}; will retry" }
            false
        }
    }

    /**
     * Whether [handler]'s local digest at [max] differs from the server's. False for an opted-out
     * domain and for any comparison that could not be made — a failure is logged and skipped, never
     * thrown.
     *
     * Callers cast [SyncDomainHandler]<*> to [SyncDomainHandler]<Any> before calling here,
     * mirroring the [SyncCatchUpClient.catchUpAll] pattern. The generic type parameter is not
     * observed inside this method — only [SyncDomainHandler.domainName] and
     * [SyncDomainHandler.localDigestRows] are called, both of which are type-parameter-agnostic.
     */
    private suspend fun <T : Any> hasDrifted(
        handler: SyncDomainHandler<T>,
        max: Long,
    ): Boolean {
        try {
            val rows = handler.localDigestRows(max) ?: return false // null = opted out
            val local = DigestComputer.compute(max, rows)
            val remote = fetchDigest(handler.domainName, max) ?: return false
            return local.count != remote.count || local.hash != remote.hash
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.warn(e) { "Reconcile failed for ${handler.domainName}; skipping" }
            return false
        }
    }

    /** The server's digest of [domainName] at [max]; null, logged and reported, when it could not be had. */
    private suspend fun fetchDigest(
        domainName: String,
        max: Long,
    ): DomainDigest? =
        when (val fetched = digestClient.fetch(domainName, max)) {
            is AppResult.Success -> {
                fetched.data
            }

            is AppResult.Failure -> {
                logger.warn { "Digest fetch failed for $domainName: ${fetched.error.code}" }
                reportConnectionIssue(fetched.error)
                null
            }
        }

    /**
     * Repair a drifted domain. For an [AccessFilteredSyncHandler] a plain upsert-only re-pull cannot
     * remove rows the server no longer counts (a revoked share leaves inaccessible rows local), so
     * the digest would detect drift on EVERY pass and never converge. Route these through the same
     * transient catch-up + prune sequence as [SyncEngine.handleAccessChanged], giving `AccessChanged`
     * its lifecycle backstop: a dropped access frame heals on the next reconcile edge. Every other
     * domain re-pulls from zero and, through [UnreturnedRowPruner], removes the rows the pull did not
     * return: the server no longer has them (a restore to an older backup), and kept they would hold
     * the digest apart forever.
     */
    private suspend fun <T : Any> repairDrift(handler: SyncDomainHandler<T>) {
        if (handler is AccessFilteredSyncHandler) {
            logger.info { "Digest drift on ${handler.domainName} (access-gated); re-deriving + pruning" }
            when (val ids = catchUp.catchUpTransient(handler)) {
                is AppResult.Success -> {
                    handler.pruneTo(ids.data, currentEpochMilliseconds())
                }

                is AppResult.Failure -> {
                    logger.warn { "Access-gated re-derive failed for ${handler.domainName}: ${ids.error.code}" }
                }
            }
        } else if (handler is UnreturnedRowPruner) {
            logger.info { "Digest drift on ${handler.domainName}; re-pulling from 0" }
            when (val pulled = catchUp.catchUpFromZeroReporting(handler)) {
                is AppResult.Success -> {
                    val complete = pulled.data as? FromZeroPull.Complete
                    if (complete != null) handler.pruneUnreturned(complete, currentEpochMilliseconds())
                }

                is AppResult.Failure -> {
                    logger.warn { "Re-pull failed for ${handler.domainName}: ${pulled.error.code}" }
                }
            }
        } else {
            logger.info { "Digest drift on ${handler.domainName}; re-pulling from 0" }
            catchUp.catchUpFromZero(handler).onFailure { error ->
                logger.warn { "Re-pull failed for ${handler.domainName}: ${error.code}" }
            }
        }
    }
}
