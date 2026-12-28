package com.calypsan.listenup.client.features.rest

import android.graphics.BitmapFactory
import androidx.core.graphics.blue
import com.calypsan.listenup.core.IODispatcher
import androidx.core.graphics.green
import androidx.core.graphics.red
import com.calypsan.listenup.client.presentation.player.SleepCountdowns
import kotlinx.coroutines.withContext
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
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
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
    if (isTelevision) ListenUpTheme(darkTheme = true, dynamicColor = false) { ScreenRestHost(rest, ::lightOfCover) }
}

/** Tells a resting screen which book plays, or which part of one. */
@Composable
internal fun RestOverPlayingBook(
    viewModel: PlayerViewModel,
    parts: PlayingPartViewModel,
) {
    val rest = LocalScreenRest.current ?: return
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val playing = (state as? PlayerUiState.Loaded)?.takeIf { it.phase.isListening }?.book
    val partState by parts.uiState.collectAsStateWithLifecycle()
    val part = partState.part?.takeIf { it.bookId.value == playing?.id }
    DisposableEffect(rest) { onDispose { rest.covers = [] } }
    DisposableEffect(rest, playing, part) {
        rest.book =
            playing?.let { book ->
                RestingBook(
                    id = book.id,
                    title = book.title,
                    part = part?.name,
                    coverPath = book.coverPath,
                    coverHash = book.coverHash,
                    timeLeft = { viewModel.progress.value.leftToTheMinute(part) },
                    isPausingSoon = { viewModel.isPausingSoon },
                )
            }
        onDispose { rest.book = null }
    }
}

/** What is left of [part], or else of the book. */
private fun PlayerProgress.leftToTheMinute(part: PlayingPart?): Duration =
    (part?.leftMs(bookPositionMs) ?: bookRemainingMs).milliseconds.inWholeMinutes.minutes

/** Audio is playing, or is about to again by itself. */
private val PlayerPhase.isListening: Boolean
    get() =
        this == PlayerPhase.Playing || this == PlayerPhase.Buffering || this == PlayerPhase.Reconnecting ||
            this == PlayerPhase.SleepFading

private const val LAST_MINUTE_MS = 60_000L

private val PlayerViewModel.isPausingSoon: Boolean
    get() {
        val loaded = uiState.value as? PlayerUiState.Loaded ?: return false
        val left = SleepCountdowns.remainingMs(loaded.sleepTimer, progress.value, loaded.settings.speed)
        return loaded.phase == PlayerPhase.SleepFading || (left != null && left <= LAST_MINUTE_MS)
    }

private const val SAMPLE_SIDE = 24

/** How bright the cover in the file at [path] is, from 0 to 1, or null if it can't be read. */
private suspend fun lightOfCover(path: String): Float? =
    withContext(IODispatcher) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val small =
            BitmapFactory.Options().apply {
                inSampleSize = (minOf(bounds.outWidth, bounds.outHeight) / SAMPLE_SIDE).coerceAtLeast(1)
            }
        BitmapFactory.decodeFile(path, small)?.let { cover ->
            val pixels = IntArray(cover.width * cover.height)
            cover.getPixels(pixels, 0, cover.width, 0, 0, cover.width, cover.height)
            pixels
                .map { (it.red * RED + it.green * GREEN + it.blue * BLUE) / BRIGHTEST }
                .average()
                .toFloat()
        }
    }

/** How much each colour adds to how bright something looks ([sRGB](https://www.w3.org/TR/WCAG22/#dfn-relative-luminance)). */
private const val RED = 0.2126f
private const val GREEN = 0.7152f
private const val BLUE = 0.0722f
private const val BRIGHTEST = 255f
