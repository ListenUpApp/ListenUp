package com.calypsan.listenup.client.features.rest

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import com.calypsan.listenup.client.presentation.player.ChapterName
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How long nobody presses anything before the screen rests: sooner over a book, which plays on for hours. */
internal val RestsWhileListening = 2.minutes
internal val RestsElsewhere = 5.minutes

/** The book in the player while the screen rests. */
data class RestingBook(
    val id: String,
    val title: String,
    val author: String,
    val coverPath: String?,
    val coverHash: String?,
    /** To the minute, so that reading it changes nothing more often than its words do. */
    val timeLeft: () -> Duration,
    /** Whether the sleep timer pauses it within a minute. */
    val isPausingSoon: () -> Boolean = { false },
    /** The part of it that plays on its own, by its name, or null for the book itself. */
    val part: String? = null,
    /** The chapter it is at, or null for a book without chapters. */
    val chapter: ChapterName? = null,
    /** Whether it can be heard, or is about to be. Otherwise somebody paused it. */
    val isPlaying: Boolean = true,
)

/** Another book's cover on a resting screen. */
data class RestingCover(
    val bookId: String,
    val title: String,
    val coverPath: String?,
    val coverHash: String?,
    /** For the cover drawn for a book without one. */
    val author: String = "",
)

/** Where a resting screen's covers come from. */
internal interface RestingLibrary {
    /** Draws the covers behind the playing book, row by row, or none where there are too few. */
    suspend fun drawWall(playingBookId: String): List<RestingCover>

    /** The file of a cover that wasn't on the device yet, or null if it can't be had. It keeps no visible cover waiting. */
    suspend fun fetchCover(bookId: String): String?
}

/**
 * Whether the screen of a television rests. A picture that stands still for hours leaves its mark on an OLED screen, so
 * when nobody has pressed anything for a while something mostly black takes its place.
 */
@Stable
class ScreenRest {
    var isResting by mutableStateOf(false)
        private set

    /** Null while none is in the player, or it can't go on. */
    var book by mutableStateOf<RestingBook?>(null)

    val isListening: Boolean get() = book?.isPlaying == true

    /** From the library that is open. Empty while none is: then nobody's books show. */
    var covers by mutableStateOf<List<RestingCover>>([])

    /** The library that is open, for the covers behind a playing book. */
    internal var library: RestingLibrary? = null

    private val presses = MutableStateFlow(0)

    /** Somebody pressed something. */
    fun touched() {
        presses.update { it + 1 }
    }

    fun wake() {
        isResting = false
        touched()
    }

    /**
     * Lets the screen rest [after] the last press, again and again.
     *
     * @param prepare What has to be done before it can. The screen stays as it is meanwhile, and a press calls it off.
     */
    internal suspend fun watch(
        after: Duration,
        prepare: suspend () -> Unit = {},
    ) {
        presses.collectLatest {
            if (isResting) return@collectLatest
            delay(after)
            prepare()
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
