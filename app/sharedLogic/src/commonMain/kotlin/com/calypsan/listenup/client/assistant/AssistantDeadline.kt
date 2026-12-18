package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.client.playback.HEADLESS_START_BOUND
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * One assistant call's time, from its arrival to its answer. Everything the call waits on (the sign-in, the player's
 * restore, a book's start) waits only for what is [left], so the answer, the fallback of opening ListenUp included,
 * always arrives inside [HEADLESS_START_BOUND], with [ANSWER_MARGIN] kept back for the answer's way back to the
 * assistant. Each wait keeps its own bound too; the deadline only ever shortens one.
 */
class AssistantDeadline(
    timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val waitsEnd = timeSource.markNow() + (HEADLESS_START_BOUND - ANSWER_MARGIN)

    /** How long the call may still wait before it must answer; zero once that time is spent. */
    val left: Duration get() = (-waitsEnd.elapsedNow()).coerceAtLeast(Duration.ZERO)

    private companion object {
        /** The answer's way back: building it, and the binder call that carries it to the assistant. */
        val ANSWER_MARGIN = 2.seconds
    }
}
