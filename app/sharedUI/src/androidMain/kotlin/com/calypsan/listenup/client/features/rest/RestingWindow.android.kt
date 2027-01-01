package com.calypsan.listenup.client.features.rest

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

@Composable
internal actual fun RestingWindow(staysOn: Boolean) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    // Before the window first shows: an effect that is launched would let it dim the player for a frame.
    DisposableEffect(window) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setWindowAnimations(0)
        onDispose {}
    }
    LaunchedEffect(window, staysOn) {
        if (staysOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}
