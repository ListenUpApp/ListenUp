package com.calypsan.listenup.client.widget

import android.graphics.Bitmap
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.NowListeningBook
import com.calypsan.listenup.client.presentation.nowlistening.differsOnlyInTime
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.runningFold

private val logger = KotlinLogging.logger {}

/** What the phone's home screen offers the widget. A seam over the system so [WidgetFeed] is testable. */
internal interface WidgetHost {
    /** Whether any widget is on a home screen. */
    val placed: StateFlow<Boolean>

    /** Whether the screen is on. */
    val screenOn: Flow<Boolean>

    /** Counts up when the widget must be drawn afresh though its content is unchanged, as when the language changes. */
    val redraws: StateFlow<Int>

    /** Draws every placed widget from [WidgetFeed.model]. */
    suspend fun draw()

    /**
     * While [isPlaying], asks the system to check on the widget later even if this process has died by then, so a crash
     * can't leave "playing" on the home screen. Otherwise calls that off.
     */
    fun watchOver(isPlaying: Boolean)
}

/** The pictures for the shown books: a seam over [WidgetCovers]. */
internal interface CoverSource {
    /** The covers already on this device, by book id. */
    suspend fun load(books: List<NowListeningBook>): Map<String, Bitmap>

    /** Fetches the covers the server has and this device lacks; whether any arrived. */
    suspend fun fetchMissing(books: List<NowListeningBook>): Boolean
}

/**
 * Keeps every placed widget showing [nowListening]. Does nothing while no widget is placed, and with the screen off
 * lets listening time pass undrawn, catching up when the screen comes on.
 */
internal class WidgetFeed(
    private val nowListening: Flow<NowListening>,
    /** The listener's choice of colours, known before [model] is. */
    val usesWallpaperColors: Flow<Boolean>,
    private val covers: CoverSource,
    private val host: WidgetHost,
    private val loadStrings: suspend () -> WidgetStrings,
) {
    /** What the widget draws, or null before anything is known. */
    val model: StateFlow<WidgetModel?>
        field = MutableStateFlow(null)

    /** Follows the player and the library until the caller's scope is cancelled. */
    suspend fun run() {
        host.placed.collectLatest { isPlaced ->
            if (isPlaced) {
                follow()
            } else {
                model.value = null
                host.watchOver(isPlaying = false)
            }
        }
    }

    /** Draws what is known now, once anything is: after a tap, and when the system checks back. */
    suspend fun drawNow() {
        val current = model.filterNotNull().first()
        host.draw()
        host.watchOver(current.isPlaying)
    }

    private suspend fun follow() {
        combine(
            flow = nowListening.whileSeen(host.screenOn),
            flow2 = usesWallpaperColors,
            flow3 = host.redraws,
            transform = ::Triple,
        ).collectLatest { [content, wallpaper, _] ->
            try {
                show(content, wallpaper)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The next change draws again; a widget that failed once must not stop the ones after it.
                logger.warn(e) { "Could not draw the home-screen widget" }
            }
        }
    }

    private suspend fun show(
        content: NowListening,
        wallpaper: Boolean,
    ) {
        val books = (content as? NowListening.Listening)?.let { [it.book] + it.upNext }.orEmpty()
        val latest =
            WidgetModel(
                content = content,
                covers = covers.load(books),
                strings = loadStrings(),
                usesWallpaperColors = wallpaper,
            )
        publish(latest)
        if (covers.fetchMissing(books)) publish(latest.copy(covers = covers.load(books)))
    }

    private suspend fun publish(latest: WidgetModel) {
        model.value = latest
        host.watchOver(latest.isPlaying)
        host.draw()
    }
}

/** This content, except that time passing alone ([differsOnlyInTime]) waits for the screen to come on. */
private fun Flow<NowListening>.whileSeen(screenOn: Flow<Boolean>): Flow<NowListening> =
    combine(screenOn, ::Pair)
        .runningFold<Pair<NowListening, Boolean>, NowListening?>(null) { drawn, [latest, isOn] ->
            if (!isOn && drawn?.differsOnlyInTime(latest) == true) drawn else latest
        }.filterNotNull()
        .distinctUntilChanged()
