package com.calypsan.listenup.client.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import com.calypsan.listenup.client.data.auth.SignInDecision

/**
 * Asks [decision] for the sign-in each time the app comes to the front: the first time joins the one the process made
 * at launch, and each later one tries again a sign-in that couldn't be read.
 */
@Composable
internal fun DecideSignInAtEachForeground(decision: SignInDecision) {
    LifecycleStartEffect(decision) {
        decision.startOnScreen()
        onStopOrDispose { }
    }
}

/** Keeps a stored sign-in from taking the screen's place while [isInUse]: the listener is signing in by hand. */
@Composable
internal fun HoldStoredSignInWhile(
    isInUse: Boolean,
    decision: SignInDecision,
) {
    LaunchedEffect(isInUse, decision) {
        if (isInUse) decision.holdWhileSigningIn()
    }
}
