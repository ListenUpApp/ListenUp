package com.calypsan.listenup.client.design.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateListOf

/**
 * The sheets and dialogs that are up, in the order they opened. Each opens a window of its own over the app, and the
 * app-wide snackbar is drawn beneath them, so a message shown now could go unseen. One that matters is said inside a
 * sheet or dialog that [says errors itself][errors], or waits for [isAnyOpen] to turn false.
 */
@Stable
internal class OpenOverlays {
    /** One entry for each: where it says errors, or null when it doesn't. */
    private val open = mutableStateListOf<OverlayErrors?>()

    /** Whether a sheet or dialog covers the app. */
    val isAnyOpen: Boolean get() = open.isNotEmpty()

    /** Where the latest sheet or dialog that says errors itself says them; null when none that is up does. */
    val errors: OverlayErrors? get() = open.lastOrNull { it != null }

    fun opened(errors: OverlayErrors?) {
        open.add(errors)
    }

    fun closed(errors: OverlayErrors?) {
        open.remove(errors)
    }
}

/** The app's one list: a process has one window stack. */
internal val LocalOpenOverlays = staticCompositionLocalOf { AppOverlays }

private val AppOverlays = OpenOverlays()

/**
 * Counts the sheet or dialog this is in as open, while it is composed. An error reported meanwhile goes to [errors]
 * when it has one, and is not said again by the app; without one the error waits until everything has closed.
 */
@Composable
internal fun CountAsOpenOverlay(errors: OverlayErrors? = null) {
    val overlays = LocalOpenOverlays.current
    DisposableEffect(overlays, errors) {
        overlays.opened(errors)
        onDispose { overlays.closed(errors) }
    }
}
