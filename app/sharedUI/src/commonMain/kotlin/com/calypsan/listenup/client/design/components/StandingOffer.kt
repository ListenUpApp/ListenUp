package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
    private var onAppClosed: () -> Unit = {}

    /** The height the offer takes while it shows, else zero. Everything under it on the screen stays clear of that. */
    var height by mutableStateOf(0.dp)

    /** The height of the phone shell's own bars, which the offer stands above there. */
    var shellBarsHeight by mutableStateOf(0.dp)

    /** The width of the wide shell's rail, which the offer stands beside there. */
    var shellRailWidth by mutableStateOf(0.dp)

    /**
     * What covers the page now and shows the offer itself, the latest last: the open player, or the document reader. An
     * offer on the page would be out of reach. One may still be leaving as the next comes.
     */
    val covers = mutableStateListOf<Any>()

    /** The [ScreenMessages] with a message up. */
    private val screensWithMessage = mutableStateSetOf<Any>()

    /** Whether a screen shows a message of its own now. */
    val isScreenShowingMessage: Boolean get() = screensWithMessage.isNotEmpty()

    fun screenShowsMessage(
        screen: Any,
        isShowing: Boolean,
    ) {
        val _ = if (isShowing) screensWithMessage.add(screen) else screensWithMessage.remove(screen)
    }

    /**
     * Takes down the offer that stands, and runs [offer], which shows the next. It outlives the screen that asks. If the
     * app is closed before the next one, [onAppClosed] runs: playback, and so the process, may go on without a screen.
     */
    fun replaceWith(
        onAppClosed: () -> Unit = {},
        offer: suspend SnackbarHostState.() -> Unit,
    ) {
        current?.cancel()
        this.onAppClosed = onAppClosed
        current = viewModelScope.launch { snackbars.offer() }
    }

    override fun onCleared() = onAppClosed()
}

/** Null where there is no app around the screen, as in a preview: nothing stands there. */
internal val LocalStandingOffer = compositionLocalOf<StandingOffer?> { null }

/**
 * Draws [screens] with the [StandingOffer] over them, just above the mini player.
 *
 * The offer stays until it is answered, so it must not cover anything. It takes its room the way the mini player does,
 * through [LocalNowPlayingInsets]: whatever a screen docks at the bottom, and the end of what it scrolls, moves up
 * above it. It is drawn once, out here, so moving between screens neither doubles it nor takes it down.
 *
 * @param isShellUp whether the shell is on top, whose own bars the offer stands above.
 * @param isAllowed false over a screen that needs the whole window. The offer is back after it.
 */
@Composable
internal fun StandingOfferArea(
    isShellUp: Boolean,
    isAllowed: Boolean,
    screens: @Composable () -> Unit,
) {
    val offerHeight = standingOfferClearance()
    val player = LocalNowPlayingInsets.current
    val withOffer = if (offerHeight > 0.dp) WindowInsets(bottom = bottomClearance() + offerHeight) else player
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalNowPlayingInsets provides withOffer, content = screens)
        if (LocalStandingOffer.current?.run { covers.isEmpty() } == true) StandingOfferBar(isShellUp, isAllowed)
    }
}

/** The offer over a page. */
@Composable
private fun BoxScope.StandingOfferBar(
    isShellUp: Boolean,
    isAllowed: Boolean,
) {
    val standing = LocalStandingOffer.current ?: return
    val railWidth = if (isShellUp) standing.shellRailWidth else 0.dp
    val barsHeight = maxOf(bottomClearance(), if (isShellUp) standing.shellBarsHeight else 0.dp)
    StandingOfferSnackbar(
        standing = standing,
        isAllowed = isAllowed,
        modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = railWidth, bottom = animatedClearance(barsHeight, label = "standingOfferPosition")),
    )
}

/**
 * The offer in what covers the page, for as long as that is on the screen: the open player, or the document reader.
 * [StandingOfferArea] doesn't show it meanwhile, and has it back after: the same offer, neither lost nor made again.
 */
@Composable
internal fun StandingOfferOnCover(modifier: Modifier = Modifier) {
    val standing = LocalStandingOffer.current ?: return
    val cover = remember { Any() }
    DisposableEffect(standing) {
        standing.covers += cover
        onDispose { standing.covers -= cover }
    }
    if (standing.covers.lastOrNull() === cover) {
        StandingOfferSnackbar(standing = standing, isAllowed = true, modifier = modifier)
    }
}

/** The offer itself, which gives way to a message for as long as that takes: only one snackbar may show at a time. */
@Composable
private fun StandingOfferSnackbar(
    standing: StandingOffer,
    isAllowed: Boolean,
    modifier: Modifier,
) {
    val isMessageShowing = LocalSnackbarHostState.current.currentSnackbarData != null || standing.isScreenShowingMessage
    val density = LocalDensity.current
    Box(modifier.onSizeChanged { standing.height = with(density) { it.height.toDp() } }) {
        if (isAllowed && !isMessageShowing) SnackbarHost(standing.snackbars)
    }
}

/** The room the [StandingOffer] takes now, which opens and closes on the mini player's spring. */
@Composable
internal fun standingOfferClearance(): Dp =
    animatedClearance(LocalStandingOffer.current?.height ?: 0.dp, label = "standingOfferClearance")

/**
 * Where a screen shows messages of its own, in a [host]: the [StandingOffer] gives way while one is up.
 * [ListenUpScaffold] puts its snackbars in one; a screen without it does so itself.
 */
@Composable
internal fun ScreenMessages(
    modifier: Modifier = Modifier,
    host: @Composable () -> Unit,
) {
    val standing = LocalStandingOffer.current
    val screen = remember { Any() }
    DisposableEffect(standing) { onDispose { standing?.screenShowsMessage(screen, isShowing = false) } }
    Box(modifier.onSizeChanged { standing?.screenShowsMessage(screen, isShowing = it.height > 0) }) { host() }
}
