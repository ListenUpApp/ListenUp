package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.auth.SessionParking
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncStreamClient
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * Drives automatic reconnection while the sync firehose is down.
 *
 * Reachability is derived purely from the firehose connection, and the stream client's resubscribe
 * loop only ever retries the *stored* URL — so a server that returns at a new IP/port (or after a
 * restart) can leave the client stuck offline. This supervisor closes that gap: whenever the
 * firehose is not connected, it periodically (1) re-resolves the live server URL ([reevaluate] →
 * mDNS relocation + remote fallback), (2) probes the resolved active URL with the unauthenticated
 * [InstanceRepository.verifyServer], and (3) either kicks an immediate reconnect
 * ([SyncStreamClient.reconnectNow]) when it's the same instance, or parks the session while a server
 * with another instanceId answers, and goes on with it once its own is back. The library stays either way.
 * A wedged same-URL socket needs no dedicated rebuild seam here:
 * the RPC channel's generation invalidation dials a fresh connection on reconnect.
 *
 * Offline-first / never-stranded: never blocks, never clears the configured URL; the manual
 * "Change Server" path remains the explicit fallback.
 *
 * The loop is gated on a boolean "is connected" (not the raw [ConnectionState]) so the stream
 * client's Connecting↔Disconnected backoff oscillation doesn't restart it; the probe interval
 * escalates on sustained failure so a long outage doesn't sweep mDNS every few seconds.
 *
 * @param reevaluate re-points the active URL at a reachable address (wired to
 *   `ConnectionCoordinator.reevaluate`); a lambda so this stays unit-testable.
 * @param parking keeps the session from a DIFFERENT server found at the active URL.
 * @param reportProbe reports probe reachability into the health store's oracle; a lambda to stay
 *   unit-testable.
 */
internal class ReconnectionSupervisor(
    private val engineState: SyncEngineState,
    private val instanceRepository: InstanceRepository,
    private val serverConfig: ServerConfig,
    private val syncStreamClient: SyncStreamClient,
    private val authSession: AuthSession,
    private val errorBus: ErrorBus,
    private val parking: SessionParking,
    private val reevaluate: suspend () -> Unit,
    private val scope: CoroutineScope,
    private val probeIntervalMillis: Long = DEFAULT_PROBE_INTERVAL_MS,
    private val reportProbe: (Boolean) -> Unit = {},
) {
    /** Start observing connection state. Call once at app start. */
    fun start() {
        scope.launch {
            engineState
                .observe()
                .map { it.realtimeWanted && it.connection !is ConnectionState.Connected }
                .distinctUntilChanged()
                .collectLatest { needsRecovery ->
                    // collectLatest cancels the running recovery loop the moment we become Connected
                    // — or the moment the engine is stopped on purpose. Gating on the Boolean (not the
                    // raw ConnectionState) means the stream client's Connecting<->Disconnected backoff
                    // flapping does NOT keep restarting the loop. A deliberate stop (Android leaving
                    // the foreground) is not an outage: recovering it meant a reconnect kick every ~2 s
                    // for as long as the process lived.
                    try {
                        if (needsRecovery) recoveryLoop()
                    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.warn(e) { "Reconnection recovery failed; supervisor continues" }
                    }
                }
        }
    }

    /** Parks the session if the server at [active] isn't the library's own, or goes on with it. True for another. */
    private suspend fun heedIdentity(
        active: ServerUrl,
        serverId: String,
    ): Boolean {
        val ownId = serverConfig.getLibraryServerId() ?: serverConfig.getConnectedServerId() ?: return false
        // Somebody may have chosen another server while this one was being asked.
        if (serverConfig.getActiveUrl() != active) return false
        if (serverId == ownId) {
            // Storage knows whether one is parked. The state may have been decided before that was read.
            if (authSession.authState.value !is AuthState.Authenticated) parking.unpark()
            return false
        }
        if (authSession.authState.value is AuthState.Authenticated) {
            logger.info { "Another server answers ($ownId -> $serverId); re-auth required" }
            // It may be somebody else's, on their network, so nothing is cleared here. That takes a sign-in to it,
            // which is their yes.
            parking.park()
            errorBus.emit(AuthError.ServerInstanceChanged())
        }
        return true
    }

    private suspend fun recoveryLoop() {
        var interval = probeIntervalMillis
        while (currentCoroutineContext().isActive) {
            try {
                val active =
                    run {
                        reevaluate() // re-point the active URL at a reachable address first
                        serverConfig.getActiveUrl()
                    } ?: return // no server configured — nothing to recover

                when (val probe = instanceRepository.verifyServer(active.value)) {
                    is AppResult.Success -> {
                        reportProbe(true)
                        val isAnother = heedIdentity(active, serverId = probe.data.serverInfo.instanceId)
                        if (isAnother || authSession.authState.value is AuthState.SessionLapsed) {
                            // A lapsed session can't ride reconnectNow() to recovery — the resubscribe
                            // would only surface the same auth failure again (this call was the spam
                            // amplifier, resetting the stream backoff on every successful
                            // unauthenticated probe). Keep probing slowly; the engine's auth gate
                            // resumes the firehose on re-auth.
                            interval = MAX_PROBE_INTERVAL_MS
                        } else {
                            // Same instance (or no stored id to compare): server is live — kick the
                            // resubscribe loop now. On success the connection flips to Connected and
                            // collectLatest cancels us.
                            syncStreamClient.reconnectNow()
                            interval = probeIntervalMillis // reachable again → probe promptly until Connected
                        }
                    }

                    is AppResult.Failure -> {
                        reportProbe(false)
                        logger.debug { "Reconnect probe failed: ${probe.error.code}" }
                        interval = (interval * 2).coerceAtMost(MAX_PROBE_INTERVAL_MS) // back off while down
                    }
                }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failure INSIDE a recovery iteration (most likely reevaluate's mDNS/IO sweep
                // throwing during a network change) must NOT end the loop. The collector re-invokes
                // this only on a fresh Disconnected->Connected edge — which recovery itself is what
                // produces — so a propagated throw latches recovery off for the whole process until
                // relaunch. Log, back off on the same escalating schedule as a failed probe, and keep
                // trying (the escalating delay below prevents a hot-spin on a persistently-throwing
                // reevaluate).
                logger.warn(e) { "Reconnect recovery iteration failed; backing off and retrying" }
                interval = (interval * 2).coerceAtMost(MAX_PROBE_INTERVAL_MS)
            }

            delay(interval)
        }
    }

    private companion object {
        /**
         * Probe floor: how soon after the firehose drops we first re-check reachability, and the
         * cadence we snap back to the moment the server answers again. Kept tight so recovery feels
         * near-instant while the app is open; the interval escalates to [MAX_PROBE_INTERVAL_MS] on
         * sustained failure so a long outage doesn't sweep mDNS every couple of seconds.
         */
        const val DEFAULT_PROBE_INTERVAL_MS = 2_000L
        const val MAX_PROBE_INTERVAL_MS = 60_000L
    }
}
