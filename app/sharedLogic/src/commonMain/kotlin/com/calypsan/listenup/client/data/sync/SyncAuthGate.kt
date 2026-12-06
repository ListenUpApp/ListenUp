package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.client.domain.model.AuthState
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * Keeps the sync firehose quiet while the session has lapsed.
 *
 * On [AuthState.SessionLapsed] it disconnects the stream client, parking the reconnect loop entirely; the stream
 * client's own read-idle watchdog is only the backstop if this chain is wedged. While lapsed, [isParked] tells every
 * wake (foreground, pull-to-refresh, a reconnect edge) not to reopen the firehose or page the server: each
 * authenticated call would be refused, and one catch-up pass is about 60 of them. On the
 * SessionLapsed→Authenticated edge (signing in again) it reconnects and runs [onRestored], so everything a parked
 * wake skipped heals at once.
 */
internal class SyncAuthGate(
    private val authState: StateFlow<AuthState>,
    private val stream: SyncStreamClient,
    private val scope: CoroutineScope,
    private val onRestored: suspend () -> Unit,
) {
    private var job: Job? = null

    /** Start following the auth state, unless already following it. */
    fun ensureRunning() {
        if (job?.isActive == true) return
        job =
            scope.launch {
                var previous: AuthState? = null
                authState.collect { current ->
                    // Guard per item so a transient failure logs and the gate KEEPS COLLECTING —
                    // an uncaught throw in an appScope collector kills the process on Kotlin/Native.
                    try {
                        val before = previous
                        previous = current
                        when {
                            current is AuthState.SessionLapsed -> {
                                logger.info { "Session lapsed — parking the sync firehose" }
                                stream.disconnectAndJoin()
                            }

                            current is AuthState.Authenticated && before is AuthState.SessionLapsed -> {
                                logger.info { "Session restored — resuming the firehose + forced reconcile" }
                                stream.connect()
                                onRestored()
                            }
                        }
                    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.warn(e) { "Auth-gate handling failed; gate continues" }
                    }
                }
            }
    }

    /** Stop following the auth state, handing back the job so the caller can join it. */
    fun detach(): Job? = job.also { job = null }

    /** Whether the session has lapsed, so [caller] must not reopen the firehose or page the server. */
    fun isParked(caller: String): Boolean {
        if (authState.value !is AuthState.SessionLapsed) return false
        logger.info { "$caller skipped: the session has lapsed; the firehose resumes on sign-in" }
        return true
    }
}
