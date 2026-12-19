package com.calypsan.listenup.client.data.auth

import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val logger = KotlinLogging.logger {}

/**
 * The process's one decision of who is signed in, made once, whoever asks first.
 *
 * A process can start with no screen ever shown: a car browsing ListenUp, an assistant's call, a sync or a push.
 * Each needs the sign-in decided, and each used to decide it its own way, or not at all. Here the app's launch, a car
 * and an assistant all ask the same decision: the first [start] begins it, in the process's own [scope], and every
 * later caller joins it. Only a caller's wait is bounded ([within]); the decision itself is never cancelled with a
 * wait, so a server slower to answer than any caller will wait still decides the sign-in in the end.
 *
 * Re-deciding after a deliberate change (a new server URL, a disconnect) is not this class's: those call
 * [AuthSession.initializeAuthState] directly, on a sign-in that has long been decided.
 */
class SignInDecision(
    private val auth: AuthSession,
    scope: CoroutineScope,
    private val within: Duration = SIGN_IN_WAIT,
) {
    private val deciding: Job =
        scope.launch(start = CoroutineStart.LAZY) {
            if (auth.authState.value !is AuthState.Initializing) return@launch
            try {
                auth.initializeAuthState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Nothing to answer here: every caller waits on the auth state, which stays undecided, and is answered
                // when its own wait runs out. The log is what says why.
                logger.error(e) { "Could not decide the sign-in" }
            }
        }

    /** Begins deciding the sign-in if nothing has yet, and returns at once. Any number of calls start it once. */
    fun start() {
        deciding.start()
    }

    /**
     * The sign-in once it is decided, starting the decision if nothing has yet and waiting at most [within]. Answers
     * the state as it stands when the wait ends: still [AuthState.Initializing] or [AuthState.CheckingServer] when the
     * decision outlasts it.
     */
    suspend fun awaitDecided(): AuthState {
        start()
        return withTimeoutOrNull(within) { auth.authState.first { it.isDecided } } ?: auth.authState.value
    }
}

/** Whether the sign-in is known: neither still being read at launch nor waiting on the server to say. */
private val AuthState.isDecided: Boolean
    get() = this !is AuthState.Initializing && this !is AuthState.CheckingServer

/**
 * How long a caller waits for the sign-in to be decided: long enough for a sign-in read through every secure-storage
 * retry (about 5 s at worst).
 */
internal val SIGN_IN_WAIT: Duration = 10.seconds
