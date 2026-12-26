package com.calypsan.listenup.client.features.tv

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Longer than a press, so that one press never counts as holding. */
private val HeldAfter = 500.milliseconds
private val StepEvery = 250.milliseconds

/** From here on it goes twice as fast. */
private val FasterAfter = 2.seconds

/** Short of the chapter's end, where the next one would begin by itself. */
private const val SHORT_OF_THE_END_MS = 1_000L

/** Where one chapter begins and ends in the book. */
internal data class ChapterSpan(
    val startMs: Long,
    val endMs: Long,
)

/**
 * Where a skip that is held has got to after this long. It never leaves the [chapter]: the worst that leaning on the
 * remote can do is reach the end of it.
 *
 * @param stepMs One skip, less than zero to go back.
 */
internal fun heldSkipTarget(
    fromMs: Long,
    stepMs: Long,
    heldFor: Duration,
    chapter: ChapterSpan,
): Long {
    val steps = (heldFor / StepEvery).toLong()
    val stepsBeforeFaster = (FasterAfter / StepEvery).toLong()
    val counted = steps + (steps - stepsBeforeFaster).coerceAtLeast(0)
    val end = (chapter.endMs - SHORT_OF_THE_END_MS).coerceAtLeast(chapter.startMs)
    return (fromMs + stepMs * counted).coerceIn(chapter.startMs, end)
}

/**
 * Left or Right held down in the player. The line on the screen runs ahead, and the book goes there once the key is
 * let go: one jump, rather than snatches of sound all the way.
 */
@Stable
internal class HeldSkip(
    private val scope: CoroutineScope,
    private val positionMs: () -> Long,
    private val seek: (positionMs: Long) -> Unit,
) {
    /** Where the book will go when the key is let go, or null while no key is held. */
    var targetMs by mutableStateOf<Long?>(null)
        private set

    private var holding: Job? = null

    /** A key went down. The press itself skips as usual, before this. False when it was already down. */
    fun pressed(
        stepMs: Long,
        chapter: ChapterSpan,
    ): Boolean {
        if (holding != null) return false
        holding =
            scope.launch {
                delay(HeldAfter)
                val from = positionMs()
                var heldFor = StepEvery
                while (true) {
                    targetMs = heldSkipTarget(fromMs = from, stepMs = stepMs, heldFor = heldFor, chapter = chapter)
                    delay(StepEvery)
                    heldFor += StepEvery
                }
            }
        return true
    }

    fun released() {
        holding?.cancel()
        holding = null
        targetMs?.let(seek)
        targetMs = null
    }
}
