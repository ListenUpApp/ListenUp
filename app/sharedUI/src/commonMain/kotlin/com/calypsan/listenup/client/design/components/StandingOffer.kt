package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The one offer that stays up until the listener takes it or closes it, such as Undo after a jump.
 *
 * Apart from [LocalSnackbarHostState], which shows one message after another: there, an offer nobody closes would keep
 * every later message waiting. A view model, so that it is still there after the device is turned.
 */
internal class StandingOffer : ViewModel() {
    val snackbars = SnackbarHostState()
    private var current: Job? = null

    /** Takes down the offer that stands, and runs [offer], which shows the next. It outlives the screen that asks. */
    fun replaceWith(offer: suspend SnackbarHostState.() -> Unit) {
        current?.cancel()
        current = viewModelScope.launch { snackbars.offer() }
    }
}

internal val LocalStandingOffer =
    compositionLocalOf<StandingOffer> {
        error("No StandingOffer provided")
    }

/**
 * Where the [StandingOffer] shows. It gives way to a message for as long as that takes, since only one snackbar may
 * show at a time.
 */
@Composable
internal fun StandingOfferHost(modifier: Modifier = Modifier) {
    val isMessageShowing = LocalSnackbarHostState.current.currentSnackbarData != null
    if (!isMessageShowing) SnackbarHost(LocalStandingOffer.current.snackbars, modifier)
}

/** Keeps a [StandingOfferHost] outside the shell clear of the mini player, the system's bar and the keyboard. */
@Composable
internal fun Modifier.aboveMiniPlayer(): Modifier =
    windowInsetsPadding(LocalNowPlayingInsets.current.union(WindowInsets.navigationBars).union(WindowInsets.ime))
