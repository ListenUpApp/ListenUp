package com.calypsan.listenup.client.automotive

import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.isDecided
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The sign-in as a car waits for it, from its first browse until it leaves.
 *
 * A car gives an app ten seconds from tap to content, across the root, a tab and a folder asked for in turn. So all its
 * browses share one wait of [within], and once that is spent, or the sign-in has proved unreadable, each is answered at
 * once with the state as it stands. Behind them the sign-in goes on being tried until it is decided or the car goes.
 *
 * Used from the main thread only, as the session's callbacks and the service's are.
 */
internal class CarSignIn(
    private val decision: SignInDecision,
    private val states: StateFlow<AuthState>,
    private val scope: CoroutineScope,
    private val within: Duration = CAR_SIGN_IN_WAIT,
) {
    /** This visit's one wait, shared by all its browses; null until the first of them. */
    private var wait: Job? = null
    private var retries: Job? = null

    /** Whether a car is browsing the app: from [arrive] until [leave]. */
    var isCarHere = false
        private set

    /** A car has asked for the root, the first thing any browser asks for. */
    fun arrive() {
        isCarHere = true
    }

    /** The sign-in, once decided or once this visit's one wait for it is over. */
    suspend fun await(): AuthState {
        if (!states.value.isDecided) (wait ?: begin()).join()
        return states.value
    }

    /** The car has gone: nothing is tried for it any more, and one that comes back waits afresh. */
    fun leave() {
        isCarHere = false
        retries?.cancel()
        wait = null
    }

    private fun begin(): Job {
        retries = scope.launch { decision.keepTrying() }
        return scope.launch { withTimeoutOrNull(within) { decision.awaitDecided() } }.also { wait = it }
    }
}

/** How long a car waits for the sign-in in all. Its quality rules give the app ten seconds to show what was tapped. */
private val CAR_SIGN_IN_WAIT: Duration = 3.5.seconds
