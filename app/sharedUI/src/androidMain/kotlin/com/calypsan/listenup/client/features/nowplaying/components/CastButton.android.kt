package com.calypsan.listenup.client.features.nowplaying.components

import android.content.Context
import androidx.annotation.OptIn
import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.cast.MediaRouteButtonFactory
import androidx.media3.common.util.UnstableApi
import androidx.mediarouter.app.MediaRouteButton
import com.calypsan.listenup.client.composeapp.R
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.playback.cast.isCastSupported
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

@Composable
actual fun CastButton(
    connectedDeviceName: String?,
    modifier: Modifier,
) {
    val context = LocalContext.current
    // A television is what others cast to. Elsewhere, the same guard as every Cast entry point (isCastSupported):
    // no usable Cast → no cast button, local playback unaffected (never stranded).
    if (LocalDeviceContext.current.isLeanback) return
    val available = remember(context) { isCastSupported(context) }
    if (!available) return
    // One route button for both looks: drawn as itself at rest, and the dialog opener behind the connected chip.
    val routeButton = remember(context) { castRouteButton(context) }
    if (connectedDeviceName != null) {
        // showDialog opens the controller dialog for the connected route (androidx.mediarouter's MediaRouteButton).
        CastConnectedButton(
            deviceName = connectedDeviceName,
            onOpenRoutes = { routeButton.showDialog() },
            modifier = modifier,
        )
    } else {
        AndroidView(modifier = modifier, factory = { routeButton })
    }
}

/**
 * The framework route button. MediaRouteButton's constructor computes controller contrast against the theme's
 * android:colorBackground, which the edge-to-edge Compose window leaves translucent (#0) — crashing the button — so it
 * is built in an opaque AppCompat theme instead.
 */
@OptIn(UnstableApi::class)
internal fun castRouteButton(context: Context): MediaRouteButton {
    val themed = ContextThemeWrapper(context, R.style.Theme_ListenUp_CastButton)
    return MediaRouteButton(themed).also { button ->
        // Media3's own factory, not the Cast SDK's CastButtonFactory: Cast is initialized through Media3 (see
        // initializeCast), and where that failed the SDK's factory looks for options in the manifest, which has none,
        // and throws. This one waits for the load, and fails its future when there is nothing to wait for.
        Futures.addCallback(
            MediaRouteButtonFactory.setUpMediaRouteButton(context.applicationContext, button),
            object : FutureCallback<Any?> {
                override fun onSuccess(result: Any?) = Unit

                // MediaRouteButton shows nothing until it has a route selector, so there is no cast button.
                override fun onFailure(t: Throwable) = logger.warn(t) { "Cast button setup failed — cast unavailable" }
            },
            context.mainExecutor,
        )
    }
}
