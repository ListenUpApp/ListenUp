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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private val logger = KotlinLogging.logger {}

/**
 * The process's one decision of who is signed in, made once, whoever asks first.
 *
 * A process can start with no screen ever shown: a car browsing ListenUp, an assistant's call, a sync or a push.
 * Each needs the sign-in decided, and each used to decide it its own way, or not at all. Here the app's launch, a car
 * and an assistant all ask the same decision: the first to ask begins it, in the process's own [scope], and everyone
 * who asks while it runs joins it. Only a caller's wait is bounded ([within]); the decision itself is never cancelled
 * with a wait, so a server slower to answer than any caller will wait still decides the sign-in in the end.
 *
 * Secure storage can hold a sign-in it can't read right now: an iPhone not unlocked since it restarted, an Android
 * Keystore outage. That is not a signed-out listener, so the state stays [AuthState.Initializing], which walls nobody
 * and undoes nothing, and whoever asks next tries again. Only [startOnScreen] stops waiting for storage, because a
 * listener looking at the app needs somewhere to go even if storage will never be readable again.
 *
 * Re-deciding after a deliberate change (a new server URL, a disconnect) is not this class's: those call
 * [AuthSession.initializeAuthState] directly, on a sign-in that has long been decided.
 */
class SignInDecision(
    private val auth: AuthSession,
    private val scope: CoroutineScope,
    private val within: Duration = SIGN_IN_WAIT,
) {
    private val latest = MutableStateFlow<Job>(Job().apply { complete() })
    private val settling = Mutex()

    /** Begins deciding the sign-in if it is undecided and nothing is deciding it yet, and returns at once. */
    fun start() {
        decide()
    }

    /**
     * [start], for a screen the listener is looking at. If storage still can't be read once every retry is spent, the
     * server is asked instead, as on a device with nothing stored, and the listener reaches sign-in. Nothing stored is
     * deleted, so a later launch that can read it finds the session intact.
     */
    fun startOnScreen() {
        scope.launch {
            settling.withLock {
                decide().join()
                if (auth.authState.value is AuthState.Initializing) {
                    logger.warn { "The stored sign-in can't be read; asking the server instead, deleting nothing" }
                    auth.checkServerStatus()
                }
            }
        }
    }

    /**
     * The sign-in once it is decided, starting the decision if nothing has yet and waiting at most [within]. Answers
     * [AuthState.Initializing] as soon as storage proves unreadable, and the state as it stands when the wait runs out:
     * [AuthState.Initializing] or [AuthState.CheckingServer] when the decision outlasts it.
     */
    suspend fun awaitDecided(): AuthState {
        withTimeoutOrNull(within) {
            decide().join()
            auth.authState.first { it !is AuthState.CheckingServer }
        }
        return auth.authState.value
    }

    /** The decision now running, or a new one when none is. A sign-in already decided is left alone. */
    @IgnorableReturnValue
    private fun decide(): Job =
        latest
            .updateAndGet { running ->
                if (running.isCompleted) scope.launch(start = CoroutineStart.LAZY) { attempt() } else running
            }.apply { start() }

    private suspend fun attempt() {
        if (auth.authState.value !is AuthState.Initializing) return
        try {
            auth.initializeAuthState()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nothing to answer here: every caller reads the auth state, which stays undecided for the next one to
            // try again. The log is what says why.
            logger.error(e) { "Could not decide the sign-in" }
        }
    }
}

/**
 * How long a caller waits for the sign-in to be decided: long enough for a sign-in read through every secure-storage
 * retry (about 5 s at worst).
 */
internal val SIGN_IN_WAIT: Duration = 10.seconds
