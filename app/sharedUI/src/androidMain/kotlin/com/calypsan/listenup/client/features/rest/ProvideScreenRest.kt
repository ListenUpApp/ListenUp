package com.calypsan.listenup.client.features.rest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.device.DeviceContextProvider
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** [content], and on a television [rest] over it once nobody has pressed anything for a while. */
@Composable
internal fun ProvideScreenRest(
    rest: ScreenRest,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val isTelevision = remember(context) { DeviceContextProvider(context).detect().isLeanback }
    CompositionLocalProvider(LocalScreenRest provides rest.takeIf { isTelevision }, content = content)
    if (isTelevision) ListenUpTheme(darkTheme = true, dynamicColor = false) { ScreenRestHost(rest) }
}

/** Tells a resting screen which book plays. */
@Composable
internal fun RestOverPlayingBook(viewModel: PlayerViewModel) {
    val rest = LocalScreenRest.current ?: return
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val playing = (state as? PlayerUiState.Loaded)?.takeIf { it.phase.isListening }?.book
    DisposableEffect(rest, viewModel, playing) {
        rest.book =
            playing?.let { book ->
                RestingBook(
                    id = book.id,
                    title = book.title,
                    coverPath = book.coverPath,
                    coverHash = book.coverHash,
                    timeLeft = { viewModel.progress.value.bookLeftToTheMinute },
                )
            }
        onDispose { rest.book = null }
    }
}

private val PlayerProgress.bookLeftToTheMinute: Duration
    get() = bookRemainingMs.milliseconds.inWholeMinutes.minutes

/** Audio is playing, or is about to again by itself. */
private val PlayerPhase.isListening: Boolean
    get() =
        this == PlayerPhase.Playing || this == PlayerPhase.Buffering || this == PlayerPhase.Reconnecting ||
            this == PlayerPhase.SleepFading
