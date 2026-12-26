package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Where in [bookId] the listener was before a long skip: what "Back to where I was" returns to. */
internal data class PlaceLeft(
    val bookId: BookId,
    val positionMs: Long,
)

/** A skip this long is easy to regret and hard to undo by ear. */
private val LongSkip = 1.minutes
private val StaysOnOffer = 30.seconds

/** Skips closer together than this are one: somebody still looking for a place. */
private val SameSkip = 5.seconds

/**
 * Remembers [PlaceLeft] for a while after a long skip. Skips in quick succession count as one, from where the first
 * began. Touched only on the player scope.
 */
internal class PlaceLeftKeeper(
    private val scope: CoroutineScope,
) {
    /** The place on offer, or null. */
    val place: StateFlow<PlaceLeft?>
        field = MutableStateFlow<PlaceLeft?>(null)

    private var skipBegan: PlaceLeft? = null
    private var forgetting: Job? = null

    /** The listener moved the playhead of [bookId]. */
    fun moved(
        bookId: BookId,
        fromMs: Long,
        toMs: Long,
    ) {
        // Back where they were: there is nothing left to undo.
        if (place.value?.let { it.bookId == bookId && it.positionMs == toMs } == true) return forget()
        val began = skipBegan?.takeIf { it.bookId == bookId } ?: PlaceLeft(bookId, fromMs)
        val isLong = abs(toMs - began.positionMs).milliseconds >= LongSkip
        skipBegan = began
        place.value = began.takeIf { isLong }
        forgetAfter(if (isLong) StaysOnOffer else SameSkip)
    }

    fun forget() {
        forgetting?.cancel()
        skipBegan = null
        place.value = null
    }

    private fun forgetAfter(wait: Duration) {
        forgetting?.cancel()
        forgetting =
            scope.launch {
                delay(wait)
                forget()
            }
    }
}
