package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.error.AppError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Connection state for the sync firehose. */
internal sealed interface ConnectionState {
    /** Not connected. [reason] is null at engine start, populated on disconnect. */
    data class Disconnected(
        val reason: String?,
    ) : ConnectionState

    /** Connect attempt in flight. */
    data object Connecting : ConnectionState

    /** Open firehose stream. [lastEventId] is the latest revision processed (null until first event). */
    data class Connected(
        val lastEventId: Long?,
    ) : ConnectionState
}

/**
 * Snapshot of engine-wide state exposed to UI as a `Flow<EngineSnapshot>`.
 *
 * UI reads this for ambient indicators (connection chip, "offline since X" hints,
 * diagnostics screens). UI never mutates it — mutation is internal to the engine.
 *
 * [meaningfulErrorActive] is the threshold-gated "user, you should know" signal:
 * silence is appropriate for normal recovery, signal is appropriate for sustained
 * failure. UI consumes this; below threshold UI shows nothing.
 */
internal data class EngineSnapshot(
    val connection: ConnectionState = ConnectionState.Disconnected(reason = null),
    /** How many times the stream has opened: tells one connection from the next, however short the gap between. */
    val connectionCount: Int = 0,
    val recentErrorCount: Int = 0,
    val lastSuccessAtMillis: Long? = null,
    val pendingQueueDepth: Int = 0,
    /** Terminal ops that exhausted their retry budget — dead letters awaiting user retry/dismiss or age-GC. */
    val deadLetterCount: Int = 0,
    val meaningfulErrorActive: Boolean = false,
    /**
     * Whether the app currently WANTS the firehose open — set by `SyncRepositoryImpl` when it starts
     * the engine, cleared when it deliberately disconnects. Separates an outage (wanted, not connected: recover it) from a stop the app chose
     * (Android leaving the foreground: leave it closed). The reconnection supervisor reads this;
     * without it, it fought every deliberate stop by reconnecting every couple of seconds.
     */
    val realtimeWanted: Boolean = false,
    /**
     * Whether this device's first catch-up is running: the engine started against a cursor store that had never
     * advanced. Home shows "first sync" while it does. Cleared when that catch-up ends, success or failure, so
     * nothing waits on it forever.
     */
    val isFirstCatchUp: Boolean = false,
)

private const val ERROR_COUNT_THRESHOLD = 5
private const val SUCCESS_AGE_THRESHOLD_SECONDS = 60L

/**
 * Mutable state holder for [EngineSnapshot]. Engine components mutate via the
 * `setX` / `recordX` methods; UI reads via [value] / [observe].
 */
internal class SyncEngineState {
    private val flow = MutableStateFlow(EngineSnapshot())

    /** Current snapshot. */
    val value: EngineSnapshot get() = flow.value

    /** Observable for UI consumption. Hot, replays the latest snapshot. */
    fun observe(): StateFlow<EngineSnapshot> = flow.asStateFlow()

    /** Records whether the firehose is wanted open (engine started) or deliberately closed (engine stopped). */
    fun setRealtimeWanted(wanted: Boolean) {
        flow.update { it.copy(realtimeWanted = wanted) }
    }

    /**
     * Runs [catchUp], marked as this device's first catch-up while it runs when [isFirst]. The mark clears however it
     * ends — success, a typed failure or a throw — so nothing waits on it forever.
     */
    suspend fun <T> markFirstCatchUp(
        isFirst: Boolean,
        catchUp: suspend () -> T,
    ): T {
        if (isFirst) flow.update { it.copy(isFirstCatchUp = true) }
        try {
            return catchUp()
        } finally {
            if (isFirst) flow.update { it.copy(isFirstCatchUp = false) }
        }
    }

    /** Update the firehose connection state. */
    fun setConnection(state: ConnectionState) {
        flow.update { snapshot ->
            val opened = state is ConnectionState.Connected && snapshot.connection !is ConnectionState.Connected
            snapshot.copy(connection = state, connectionCount = snapshot.connectionCount + if (opened) 1 else 0)
        }
    }

    /** Update the pending-operation queue depth. */
    fun setQueueDepth(depth: Int) {
        flow.update { it.copy(pendingQueueDepth = depth) }
    }

    /** Update the dead-letter count. */
    fun setDeadLetterCount(count: Int) {
        flow.update { it.copy(deadLetterCount = count) }
    }

    /** Record a typed engine error; bumps [EngineSnapshot.recentErrorCount] and re-evaluates the threshold. */
    @Suppress("UnusedParameter")
    fun recordError(error: AppError) {
        flow.update { snapshot ->
            val newCount = snapshot.recentErrorCount + 1
            snapshot.copy(
                recentErrorCount = newCount,
                meaningfulErrorActive = snapshot.meaningfulErrorActive || newCount >= ERROR_COUNT_THRESHOLD,
            )
        }
    }

    /** Record a successful interaction. Clears [EngineSnapshot.recentErrorCount] and refreshes [EngineSnapshot.lastSuccessAtMillis]. */
    fun recordSuccess(nowMillis: Long) {
        flow.update { snapshot ->
            snapshot.copy(
                recentErrorCount = 0,
                lastSuccessAtMillis = nowMillis,
                meaningfulErrorActive = false,
            )
        }
    }

    /**
     * Re-evaluate [EngineSnapshot.meaningfulErrorActive] against the staleness threshold. Called
     * periodically by the engine (e.g. on reconnect attempts) so a long quiet
     * period without errors still surfaces as "something's wrong" to the UI.
     */
    fun evaluateMeaningfulError(nowMillis: Long) {
        flow.update { snapshot ->
            val lastSuccess = snapshot.lastSuccessAtMillis ?: return@update snapshot
            val ageSeconds = (nowMillis - lastSuccess) / 1000L
            if (ageSeconds >= SUCCESS_AGE_THRESHOLD_SECONDS) {
                snapshot.copy(meaningfulErrorActive = true)
            } else {
                snapshot
            }
        }
    }
}
