package com.calypsan.listenup.client.data.auth

import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.awaitsStoredSignIn
import com.calypsan.listenup.client.domain.model.isDecided
import com.calypsan.listenup.client.domain.repository.AuthSession
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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
 * who asks while it runs joins it. Only a caller's wait is bounded; the decision itself is never cancelled with a
 * wait, so a server slower to answer than any caller will wait still decides the sign-in in the end.
 *
 * Secure storage can hold a sign-in it can't read right now: an iPhone not unlocked since it restarted, an Android
 * Keystore outage. That is not a signed-out listener, so the sign-in stays undecided ([isDecided]), which walls nobody
 * and undoes nothing, and whoever asks next tries again: the app coming to the front, the phone being unlocked, a car,
 * an assistant. [startOnScreen] also shows the sign-in screen meanwhile, because a listener looking at the app needs
 * somewhere to go even if storage will never be readable again. A stored sign-in that can be read after that takes the
 * screen's place, unless the listener has begun to sign in by hand ([holdWhileSigningIn]).
 *
 * Re-deciding after a deliberate change (a new server URL, a disconnect) is not this class's: those call
 * [AuthSession.initializeAuthState] directly, on a sign-in that has long been decided.
 */
class SignInDecision(
    private val auth: AuthSession,
    private val scope: CoroutineScope,
    private val within: Duration = SIGN_IN_WAIT,
    private val carWithin: Duration = CAR_SIGN_IN_WAIT,
) {
    private val latest = MutableStateFlow<Job>(Job().apply { complete() })
    private val settling = Mutex()

    /** How many sign-in forms the listener is in the middle of. */
    private val formsInUse = MutableStateFlow(0)

    /**
     * The one wait every car's browse shares, so a driver going from tab to folder spends [carWithin] once and not once
     * a screen, with the retries that go on behind it. Begun by the first car to ask while nothing is decided.
     */
    private val carWait by lazy {
        scope.launch {
            while (!auth.authState.value.isDecided) {
                decide().job.join()
                delay(CAR_RETRY_INTERVAL)
            }
        }
        scope.launch { withTimeoutOrNull(carWithin) { decide().job.join() } }
    }

    /** Begins deciding the sign-in if it is undecided and nothing is deciding it yet, and returns at once. */
    fun start() {
        decide()
    }

    /**
     * [start], for a screen the listener is looking at, each time it comes to the front. If storage still can't be read
     * once every retry is spent, the server is asked instead, as on a device with nothing stored, and the listener
     * reaches sign-in. Nothing stored is deleted, so a later try that can read it finds the session intact.
     *
     * An attempt already under way may be about to give up on storage that has just come back, so joining one that ends
     * undecided earns the screen an attempt of its own first.
     */
    fun startOnScreen() {
        scope.launch {
            settling.withLock {
                val attempt = decide()
                attempt.job.join()
                if (attempt.isJoined && auth.authState.value is AuthState.Initializing) decide().job.join()
                if (auth.authState.value is AuthState.Initializing) {
                    logger.warn { "The stored sign-in can't be read; asking the server instead, deleting nothing" }
                    auth.fallBackToSignIn()
                }
            }
        }
    }

    /**
     * The sign-in once it is decided, starting the decision if nothing has yet and waiting at most [within]. Answers as
     * soon as storage proves unreadable, and with the state as it stands when the wait runs out; [isDecided] says
     * whether it is an answer.
     */
    suspend fun awaitDecided(): AuthState {
        withTimeoutOrNull(within) {
            decide().job.join()
            auth.authState.first { it !is AuthState.CheckingServer }
        }
        return auth.authState.value
    }

    /**
     * [awaitDecided] for a car, which allows ten seconds from tap to content across all it loads: every browse shares
     * one wait of [carWithin], and once that is spent, or the sign-in has proved unreadable, each is answered at once
     * with the state as it stands. The sign-in goes on being tried behind it, every [CAR_RETRY_INTERVAL], for as long
     * as it is undecided; a car learns of a change from the state itself.
     */
    suspend fun awaitForCar(): AuthState {
        if (!auth.authState.value.isDecided) carWait.join()
        return auth.authState.value
    }

    /**
     * Keeps the stored sign-in from taking the sign-in screen's place while the listener is filling it in. Call it when
     * a form is first typed in, and cancel it once the form is empty again or gone: it never returns by itself.
     */
    suspend fun holdWhileSigningIn() {
        formsInUse.update { it + 1 }
        try {
            awaitCancellation()
        } finally {
            formsInUse.update { it - 1 }
        }
    }

    /** An attempt to decide the sign-in: its [job], and whether it was already running when it was asked for. */
    private data class Attempt(
        val job: Job,
        val isJoined: Boolean,
    )

    /** The attempt now running, or a new one when none is. A sign-in already decided is left alone. */
    @IgnorableReturnValue
    private fun decide(): Attempt {
        val own = scope.launch(start = CoroutineStart.LAZY) { attempt() }
        val current = latest.updateAndGet { running -> if (running.isCompleted) own else running }
        val isJoined = current !== own
        if (isJoined) own.cancel() else own.start()
        return Attempt(current, isJoined)
    }

    private suspend fun attempt() {
        val state = auth.authState.value
        when {
            state is AuthState.Initializing -> readStoredSignIn()
            state.awaitsStoredSignIn -> unlessSigningIn { readStoredSignIn() }
        }
    }

    /** Runs [read] while no sign-in form is in use, giving it up the moment one is. */
    private suspend fun unlessSigningIn(read: suspend () -> Unit) {
        if (formsInUse.value > 0) return
        coroutineScope {
            val reading = launch { read() }
            val yielding =
                launch {
                    formsInUse.first { it > 0 }
                    reading.cancel()
                }
            reading.join()
            yielding.cancel()
        }
    }

    private suspend fun readStoredSignIn() {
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

/** How long a car waits for the sign-in in all. Its quality rules give the app ten seconds to show what was tapped. */
internal val CAR_SIGN_IN_WAIT: Duration = 3.5.seconds

/** How often the sign-in is tried again, once a car has asked for it and it could not be read. */
internal val CAR_RETRY_INTERVAL: Duration = 30.seconds
