package com.calypsan.listenup.client.presentation.auth

import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/** How far a [SignOut] has come. */
sealed interface SignOutStep {
    /** Whether "Sign out anyway?" shows. */
    val isQuestion: Boolean get() = false

    /** Whether it is at work, so that no button does anything. */
    val isBusy: Boolean get() = false

    /** Nobody is signing out. */
    data object Idle : SignOutStep

    /** It is sending what the server doesn't have yet, or ending the session. */
    data object Working : SignOutStep {
        override val isBusy get() = true
    }

    /** Something couldn't be sent, and signing out would lose it. */
    data object Asking : SignOutStep {
        override val isQuestion get() = true
    }

    /** They said to sign out anyway, and it is ending the session. */
    data object GoingAhead : SignOutStep {
        override val isQuestion get() = true
        override val isBusy get() = true
    }
}

/**
 * Signing out as every screen does it: what the server doesn't have yet is sent first, and what can't be sent is asked
 * about before it is lost. The screens draw [step] and call back. A second tap while it is at work does nothing.
 *
 * @param scope Outlives the screen that asked, which goes away with the session.
 * @param attempt Signs out, or leaves everything as it is and returns false when that would lose something. Told to
 *   sign out even so, it always does.
 */
class SignOut(
    private val scope: CoroutineScope,
    private val attempt: suspend (evenIfUnsent: Boolean) -> Boolean,
) {
    val step: StateFlow<SignOutStep>
        field = MutableStateFlow<SignOutStep>(SignOutStep.Idle)

    /**
     * Signs out, or asks first when that would lose something. While its question stands this tries again: one that
     * nobody got to see must not keep them signed in.
     */
    fun start() {
        go(to = SignOutStep.Working) { it == SignOutStep.Idle || it == SignOutStep.Asking }
    }

    /** "Sign out anyway". */
    fun goAhead() {
        go(to = SignOutStep.GoingAhead) { it == SignOutStep.Asking }
    }

    /** Cancel: they stay signed in, and their changes go on waiting. */
    fun cancel() {
        val _ = step.compareAndSet(SignOutStep.Asking, SignOutStep.Idle)
    }

    private fun go(
        to: SignOutStep,
        isDueFrom: (SignOutStep) -> Boolean,
    ) {
        if (!isDueFrom(step.getAndUpdate { if (isDueFrom(it)) to else it })) return
        val _ =
            scope.launch {
                var next: SignOutStep = SignOutStep.Idle
                try {
                    if (!attempt(to == SignOutStep.GoingAhead)) next = SignOutStep.Asking
                } finally {
                    step.value = next
                }
            }
    }
}

/**
 * Signing out of the open library, on a device that nobody else shares. [sendUnsent] says whether the server has
 * everything. One that can't finish is reported to [errorBus] rather than ending the app.
 */
internal fun signOutOfLibrary(
    scope: CoroutineScope,
    errorBus: ErrorBus,
    sendUnsent: suspend () -> Boolean,
    logout: suspend () -> Unit,
) = SignOut(scope) { evenIfUnsent ->
    val maySignOut = evenIfUnsent || sendUnsent()
    if (maySignOut) {
        suspendRunCatching { logout() }.onFailure { error ->
            logger.error { "Sign-out did not finish: $error" }
            errorBus.emit(error)
        }
    }
    maySignOut
}
