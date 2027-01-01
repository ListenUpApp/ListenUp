package com.calypsan.listenup.client.design

import com.calypsan.listenup.client.presentation.auth.SignOut
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope

internal const val UNSENT_TITLE = "Sign out anyway?"
internal const val UNSENT_TEXT = "Some of your changes haven’t reached your server yet. Signing out now loses them."
internal const val SIGN_OUT_ANYWAY = "Sign out anyway"

/**
 * Someone who may sign out before the server has all their changes.
 *
 * @property hasUnsent Whether some of them can't be sent.
 */
internal class PersonSigningOut(
    var hasUnsent: Boolean = false,
    private val onSignedOut: () -> Unit = {},
) {
    var signOuts = 0
        private set

    /** Set, it holds back every sign-out until it completes, as a slow server does. */
    var answer: CompletableDeferred<Unit>? = null

    val signingOut = SignOut(MainScope(), ::leave)

    private suspend fun leave(evenIfUnsent: Boolean): Boolean {
        answer?.await()
        val isLeaving = evenIfUnsent || !hasUnsent
        if (isLeaving) {
            signOuts++
            onSignedOut()
        }
        return isLeaving
    }
}
