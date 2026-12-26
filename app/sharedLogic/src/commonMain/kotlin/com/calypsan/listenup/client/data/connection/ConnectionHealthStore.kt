package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.data.auth.invalidatesSession
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.ConnectionHealth
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.version.ClientIdentity
import com.calypsan.listenup.client.domain.version.Semver
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * Single source of truth for [ConnectionHealth], derived by precedence from three independent
 * signal slots: reachability (device network + transport evidence + firehose state), auth
 * liveness (via the injected `authStateFlow`), and contract-compat evidence (peer version +
 * behavioural parse failures).
 *
 * **Reachability is evidence-based, never inferred from a single connection.** The inputs, in
 * authority order: the device's own network state (offline → Unreachable, nothing overrides the
 * OS saying there is no network); a currently-connected firehose (a live heartbeat-bearing
 * connection → Reachable, regardless of older failures); otherwise the LATEST piece of
 * [ConnectionEvidence] wins — any real response (RPC success, typed business failure, positive
 * probe) proves Reachable, and only a newer network-class failure proves Unreachable. A down
 * firehose **by itself is not evidence**: the stream can wedge while unary traffic works fine
 * (the false-permanent-offline production bug), and the supervisor's probes produce authoritative
 * evidence within seconds either way.
 *
 * Every failure is dropped the moment the device gets its network back, those from while it was online
 * included: we try again rather than repeat an old verdict. The price is that a server that really is
 * down reads as reachable for a few seconds after each return, until the next call to it fails.
 *
 * Precedence — [ConnectionHealth.SessionExpired] > [ConnectionHealth.Unreachable] >
 * [ConnectionHealth.Outdated] > [ConnectionHealth.Healthy]. [ConnectionHealth.Unreachable] has no
 * ambient UI projection (offline-first: connectivity surfaces only at point of need), so it must
 * never mask the actionable sign-in prompt while auth is dead. Every signal resolves independently
 * as its own condition clears, so precedence never traps a state that should have healed.
 *
 * Absorbs the former `ConnectionIssueReporter`'s auth-edge fold as
 * `report(AppError)` — same Authenticated-guard + once-per-lapse dedup discipline, generalized to a
 * `StateFlow<AuthState>` input instead of a concrete `AuthSession`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ConnectionHealthStore(
    engineState: SyncEngineState,
    private val authStateFlow: StateFlow<AuthState>,
    private val errorBus: ErrorBus,
    private val clientIdentity: ClientIdentity,
    private val localPreferences: LocalPreferences,
    networkMonitor: NetworkMonitor,
    private val evidence: ConnectionEvidence,
    scope: CoroutineScope,
) {
    // Best-effort dedup flag — same deliberately-unsynchronized discipline as
    // ConnectionIssueReporter: the worst race is one duplicate bus emission.
    private var reportedSinceAuthenticated = false

    private val compatDetail = MutableStateFlow<String?>(null)

    private val firehoseConnected: Flow<Boolean> =
        engineState.observe().map { it.connection is ConnectionState.Connected }.distinctUntilChanged()

    private val authDead: Flow<Boolean> =
        authStateFlow.map { it is AuthState.SessionLapsed }.distinctUntilChanged()

    private val rawUnreachable: Flow<Boolean> =
        combine(
            flow = networkMonitor.onlineFlow,
            flow2 = firehoseConnected,
            flow3 = evidence.lastUpAt,
            flow4 = evidence.lastDownAt,
        ) { deviceOnline, firehoseUp, up, down ->
            !deviceOnline || (!firehoseUp && down != null && down > (up ?: Long.MIN_VALUE))
        }.distinctUntilChanged()

    // Debounced: a brief connectivity blip must not surface as Unreachable, but a sustained
    // outage does — and resolves the instant reachability returns (no debounce on the way out).
    private val unreachableSince: Flow<Long?> =
        rawUnreachable
            .flatMapLatest { unreachable ->
                if (unreachable) {
                    flow {
                        // Timestamp the instant the condition began, not the instant it surfaces —
                        // `sinceMillis` is documented as when the sustained-unreachable window opened.
                        val startedAt = currentEpochMilliseconds()
                        delay(UNREACHABLE_DEBOUNCE_MS)
                        emit(startedAt)
                    }
                } else {
                    flowOf<Long?>(null)
                }
            }.distinctUntilChanged()

    private val compat: Flow<ConnectionHealth.Outdated?> =
        combine(
            flow = compatDetail,
            flow2 = localPreferences.peerServerVersion,
            flow3 = localPreferences.peerServerApi,
            flow4 = localPreferences.outdatedDismissedFor,
        ) { detail, peerVersion, peerApi, dismissedFor ->
            val serverVersion =
                peerVersion ?: return@combine detail?.let { unknownOutdated() }
            val gap =
                evaluateVersionGap(
                    identity = clientIdentity,
                    serverVersion = serverVersion,
                    serverApi = peerApi,
                    behaviouralEvidence = detail != null,
                )
                    ?: return@combine null
            if (dismissedFor == clientIdentity.version to serverVersion) null else gap
        }.distinctUntilChanged()

    /** The current derived connection health. Hot, replays the latest value. */
    val state: StateFlow<ConnectionHealth> =
        combine(unreachableSince, authDead, compat) { since, dead, outdated ->
            when {
                // SessionExpired outranks Unreachable: unreachable has no ambient UI (offline-first),
                // and it must never mask the actionable sign-in prompt while auth is dead.
                dead -> ConnectionHealth.SessionExpired

                since != null -> ConnectionHealth.Unreachable(since)

                outdated != null -> outdated

                else -> ConnectionHealth.Healthy
            }
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, ConnectionHealth.Healthy)

    init {
        scope.launch {
            networkMonitor.onlineFlow
                .drop(1)
                .filter { online -> online }
                .collect { evidence.forgetFailures() }
        }
        // Re-arm the auth-report dedup on every return to Authenticated — mirrors
        // ConnectionIssueReporter's init, generalized to a StateFlow<AuthState>. A guarded
        // per-item try/catch keeps the collector alive across a transient failure instead of
        // dying (which would permanently break the dedup re-arm).
        scope.launch {
            authStateFlow.collect { auth ->
                try {
                    if (auth is AuthState.Authenticated) reportedSinceAuthenticated = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.warn(e) { "authDedupReset collector failed" }
                }
            }
        }
    }

    /**
     * Report a typed failure observed by a headless seam. Cheap and non-suspending — safe to
     * call redundantly from every failure branch. Dispatches on the error's shape, never both:
     * contract-mismatch evidence ([TransportError.ContractMismatch] / [TransportError.DataMalformed])
     * routes to [reportCompat] — non-blocking, independent of auth state, since a parse failure
     * can occur before first login and is never a session failure. Everything else falls through
     * to the auth path: session-invalidating errors are forwarded to the [ErrorBus] exactly once
     * per lapse — but only while currently [AuthState.Authenticated], so a failure reported before
     * first login (or while already lapsed) never surfaces a snackbar. Everything not
     * session-invalidating is swallowed. Same guard + dedup discipline as the absorbed
     * `ConnectionIssueReporter`.
     */
    fun report(error: AppError) {
        val compatEvidence =
            when (error) {
                is TransportError.ContractMismatch -> error.detail
                is TransportError.DataMalformed -> error.detail
                else -> null
            }
        if (compatEvidence != null) {
            reportCompat(compatEvidence)
            return
        }

        if (authStateFlow.value !is AuthState.Authenticated) return
        if (!error.invalidatesSession()) return
        if (reportedSinceAuthenticated) return
        reportedSinceAuthenticated = true
        errorBus.emit(error)
    }

    /**
     * Report behavioural evidence of a contract mismatch (an unparseable/deprecated response
     * slice) observed by a headless seam. Never routes through auth — a parse failure is not a
     * session failure.
     */
    fun reportCompat(detail: String) {
        compatDetail.value = detail
    }

    /**
     * Report the outcome of a reachability probe — both signs are evidence: a positive probe
     * proves the server answered (heals an Unreachable reading instantly), a negative one is a
     * genuine network-class failure to reach it.
     */
    fun reportProbe(reachable: Boolean) {
        if (reachable) evidence.reportUp() else evidence.reportDown()
    }

    /**
     * Dismiss the current Outdated hint for the peer server's currently observed version. A
     * no-op if no peer version has been observed yet.
     */
    suspend fun dismissOutdated() {
        val serverVersion = localPreferences.peerServerVersion.value ?: return
        localPreferences.setOutdatedDismissedFor(clientIdentity.version to serverVersion)
    }

    private fun unknownOutdated() =
        ConnectionHealth.Outdated(clientVersion = clientIdentity.version, serverVersion = "?")

    companion object {
        /** How long a sustained-unreachable condition must persist before it surfaces. */
        const val UNREACHABLE_DEBOUNCE_MS = 3_000L
    }
}

/**
 * Evaluates whether the observed peer server represents a meaningful version gap worth
 * surfacing as [ConnectionHealth.Outdated]. Three independent signals, checked in order:
 * a declared API contract mismatch, behavioural evidence of an unparseable response, and a
 * major-version semver gap. Minor/patch skew alone is never a signal — it's expected drift
 * between compatible releases.
 */
private fun evaluateVersionGap(
    identity: ClientIdentity,
    serverVersion: String,
    serverApi: String?,
    behaviouralEvidence: Boolean,
): ConnectionHealth.Outdated? {
    // Rule 1: API contract mismatch — a declared, unambiguous incompatibility.
    if (serverApi != null && serverApi != identity.apiVersion) {
        return ConnectionHealth.Outdated(identity.version, serverVersion)
    }
    // Rule 2: behavioural evidence (a 2xx slice we couldn't parse — Phase 3 feeds this).
    if (behaviouralEvidence) {
        return ConnectionHealth.Outdated(identity.version, serverVersion)
    }
    // Rule 3: a major-version gap. Minor/patch skew is NOT a signal (rule 4 → null).
    val client = Semver.parseOrNull(identity.version) ?: return null
    val server = Semver.parseOrNull(serverVersion) ?: return null
    return ifOrNull(client.major != server.major) {
        ConnectionHealth.Outdated(identity.version, serverVersion)
    }
}
