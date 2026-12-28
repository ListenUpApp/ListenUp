package com.calypsan.listenup.client.features.rest

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How long nobody presses anything before the screen rests: sooner over a book, which plays on for hours. */
internal val RestsWhileListening = 2.minutes
internal val RestsElsewhere = 5.minutes

/** The book somebody is listening to while the screen rests. */
data class RestingBook(
    val id: String,
    val title: String,
    val coverPath: String?,
    val coverHash: String?,
    /** To the minute, so that reading it changes nothing more often than its words do. */
    val timeLeft: () -> Duration,
    /** Whether the sleep timer pauses it within a minute. */
    val isPausingSoon: () -> Boolean = { false },
    /** The part of it that plays on its own, by its name, or null for the book itself. */
    val part: String? = null,
)

/** A cover to show on a resting screen while nothing plays. */
data class RestingCover(
    val bookId: String,
    val title: String,
    val coverPath: String?,
    val coverHash: String?,
)

/**
 * Whether the screen of a television rests. A picture that stands still for hours leaves its mark on an OLED screen, so
 * when nobody has pressed anything for a while something mostly black takes its place.
 */
@Stable
class ScreenRest {
    var isResting by mutableStateOf(false)
        private set

    /** Null while nothing plays. */
    var book by mutableStateOf<RestingBook?>(null)

    /** From the library that is open. Empty while none is: then nobody's books show. */
    var covers by mutableStateOf<List<RestingCover>>([])

    private val presses = MutableStateFlow(0)

    /** Somebody pressed something. */
    fun touched() {
        presses.update { it + 1 }
    }

    fun wake() {
        isResting = false
        touched()
    }

    /** Lets the screen rest [after] the last press, again and again. */
    internal suspend fun watch(after: Duration) {
        presses.collectLatest {
            delay(after)
            isResting = true
        }
    }
}

/** What a key does to a screen that rests. */
internal enum class RestKey(
    val wakes: Boolean,
    /** Goes on to do what it does on any screen. Every other key only wakes, so nobody skips a chapter by it. */
    val acts: Boolean,
) {
    VOLUME(wakes = false, acts = true),
    PLAY_PAUSE(wakes = true, acts = true),
    ANY_OTHER(wakes = true, acts = false),
    ;

    companion object {
        fun of(key: Key): RestKey =
            when (key) {
                Key.VolumeUp, Key.VolumeDown, Key.VolumeMute -> VOLUME
                Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause, Key.HeadsetHook -> PLAY_PAUSE
                else -> ANY_OTHER
            }
    }
}

/**
 * Where the picture stands the [turn]th time, from 0 to 1 across and down. It jumps about, yet covers the screen evenly:
 * a [Halton sequence](https://en.wikipedia.org/wiki/Halton_sequence) in bases 2 and 3.
 */
internal fun restingPlace(turn: Int): Pair<Float, Float> = halton(turn + 1, base = 2) to halton(turn + 1, base = 3)

private fun halton(
    index: Int,
    base: Int,
): Float {
    var left = index
    var share = 1f
    var place = 0f
    while (left > 0) {
        share /= base
        place += share * (left % base)
        left /= base
    }
    return place
}
