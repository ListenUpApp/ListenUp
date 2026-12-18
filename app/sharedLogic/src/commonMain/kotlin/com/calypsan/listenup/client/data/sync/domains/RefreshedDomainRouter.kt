package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.sync.SyncControl
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.coroutines.cancellation.CancellationException
import kotlin.reflect.KClass

private val logger = KotlinLogging.logger {}

/**
 * Routes a refresh [SyncControl] to its declared [RefreshStrategy], derived from the
 * catalog's [RefreshedDomain] entries. Replaces the four ad-hoc refresh lambdas that
 * used to live in the DI module: one table, one runner, all driven by the catalog.
 */
internal class RefreshedDomainRouter(
    private val refreshed: List<RefreshedDomain>,
) {
    // Trigger distinctness is not enforced here (a collision would silently keep the
    // last entry); the completeness spec asserts the catalog's triggers are distinct.
    private val byTrigger: Map<KClass<out SyncControl>, RefreshStrategy> =
        refreshed.associate { it.trigger to it.refresh }

    /**
     * Run the declared refresh for [control]. Returns `true` if a refreshed domain
     * claimed it, `false` if it is an engine/lifecycle control the dispatcher must
     * handle itself.
     */
    suspend fun dispatch(control: SyncControl): Boolean {
        val strategy = byTrigger[control::class] ?: return false
        logger.debug {
            "Control $control claimed by a refreshed domain; running ${strategy::class.simpleName ?: "anonymous"} refresh"
        }
        runStrategy(strategy)
        return true
    }

    private val byHealedChannel: Map<String, RefreshStrategy> =
        refreshed.mapNotNull { domain -> domain.healsOutboxChannel?.let { it.name to domain.refresh } }.toMap()

    /**
     * Heal a dead-lettered op on the client-only outbox channel [channelName] by running the refresh of the
     * domain that reads that channel's writes back ([RefreshedDomain.healsOutboxChannel]). Returns `false`
     * when no domain does. Best-effort like every refresh: a failed re-fetch is logged, and the next
     * lifecycle edge's [refreshAll] runs it again.
     */
    suspend fun healOutboxChannel(channelName: String): Boolean {
        val strategy = byHealedChannel[channelName] ?: return false
        runStrategy(strategy)
        return true
    }

    /**
     * Re-run every declared refresh — the lifecycle-edge recovery for the whole refreshed tier.
     * A refresh trigger is lossy, so the engine funnels every foreground/reconnect edge here to
     * self-heal any trigger dropped while the app was backgrounded or the firehose was down.
     * Derived, not declared: a new refreshed domain heals the moment it joins the catalog.
     */
    suspend fun refreshAll() {
        refreshed.forEach { runStrategy(it.refresh) }
    }

    /**
     * Re-run the declared refresh of every domain flagged [RefreshedDomain.refreshOnAccessChanged].
     * The engine funnels every `AccessChanged` reconcile here (after the reconcile's own fetches
     * complete) so a domain whose refresh reads an ACL-filtered RPC re-fetches the instant the caller's
     * accessible set changes. Derived, not declared: a new access-sensitive domain heals the moment it
     * sets the flag (see [RefreshedDomain.refreshOnAccessChanged] for the idempotency contract).
     */
    suspend fun refreshAccessSensitive() {
        refreshed.filter { it.refreshOnAccessChanged }.forEach { runStrategy(it.refresh) }
    }

    private suspend fun runStrategy(strategy: RefreshStrategy) {
        when (strategy) {
            is RefreshStrategy.Ping -> strategy.ping()
            is RefreshStrategy.Refetch -> runRefetchSafely(strategy.refetch)
        }
    }

    private suspend fun runRefetchSafely(refetch: suspend () -> Unit) {
        try {
            refetch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Refresh refetch failed; continuing" }
        }
    }
}
