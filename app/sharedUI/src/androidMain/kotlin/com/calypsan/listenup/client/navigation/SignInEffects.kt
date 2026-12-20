package com.calypsan.listenup.client.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.calypsan.listenup.client.data.auth.SignInDecision

/**
 * Has [decision] decide the sign-in for as long as the app is on screen: the first time joins the attempt the process
 * made at launch, and one that can't be read goes on being tried behind the sign-in screen.
 */
@Composable
internal fun DecideSignInWhileOnScreen(decision: SignInDecision) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, decision) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { decision.decideOnScreen() }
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
