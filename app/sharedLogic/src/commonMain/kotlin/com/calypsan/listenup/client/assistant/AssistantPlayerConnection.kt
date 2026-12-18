package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.client.playback.PlaybackController
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The player connected for an assistant's call that plays, where the app connects it through a [PlaybackController]
 * (Android's media session): nothing else connects it in a process started for the call. iOS's app connects its own
 * player, so its intents never ask for this.
 */
class AssistantPlayerConnection(
    private val controller: PlaybackController,
    private val session: PlayerSession,
    private val within: Duration = READINESS_BOUND,
) {
    /**
     * Connect the player for one call, and wait at most [within] for the restore it plays on. The caller releases the
     * hold when its call is answered; a call cancelled while the player restores releases it here.
     */
    suspend fun hold(): PlayerHold {
        controller.acquire()
        val hold = ControllerHold(controller)
        var restored = false
        try {
            withTimeoutOrNull(within) { session.state.first { it !is PlayerSessionState.Restoring } }
            restored = true
        } finally {
            if (!restored) hold.release()
        }
        return hold
    }
}

/** One call's hold on the connected player ([AssistantPlayerConnection.hold]). */
fun interface PlayerHold {
    /** Let go of the player. Only the first release counts. */
    fun release()
}

@OptIn(ExperimentalAtomicApi::class)
private class ControllerHold(
    private val controller: PlaybackController,
) : PlayerHold {
    private val released = AtomicBoolean(false)

    override fun release() {
        if (released.compareAndSet(expectedValue = false, newValue = true)) controller.releasePlayer()
    }
}
