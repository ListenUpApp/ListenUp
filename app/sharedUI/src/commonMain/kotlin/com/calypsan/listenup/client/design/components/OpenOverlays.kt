package com.calypsan.listenup.client.design.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * How many sheets and dialogs are up. Each opens a window of its own over the app, and the app-wide snackbar is drawn
 * beneath them, so a message shown now could go unseen; one that matters waits for [isAnyOpen] to turn false.
 */
@Stable
internal class OpenOverlays {
    private var count by mutableIntStateOf(0)

    /** Whether a sheet or dialog covers the app. */
    val isAnyOpen: Boolean get() = count > 0

    fun opened() {
        count++
    }

    fun closed() {
        count--
    }
}

/** The app's one count: a process has one window stack. */
internal val LocalOpenOverlays = staticCompositionLocalOf { AppOverlays }

private val AppOverlays = OpenOverlays()

/** Counts the sheet or dialog this is in as open, while it is composed. */
@Composable
internal fun CountAsOpenOverlay() {
    val overlays = LocalOpenOverlays.current
    DisposableEffect(overlays) {
        overlays.opened()
        onDispose { overlays.closed() }
    }
}
