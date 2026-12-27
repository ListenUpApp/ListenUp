package com.calypsan.listenup.web.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration

/**
 * Waits for the end of the part that plays. The browser says where its audio is about four times a second, which would
 * let the next part be heard for a moment, so this waits out the time that is left, and then looks again.
 *
 * @property untilTheEnd how long the audio still plays until the end of the part, zero or less once it is there, or null
 *   when nothing plays that has an end of its own.
 * @property onEnd called once the audio is there.
 */
internal class PartEndTimer(
    private val scope: CoroutineScope,
    private val untilTheEnd: () -> Duration?,
    private val onEnd: () -> Unit,
) {
    private var wait: Job? = null

    /** The audio started, stopped or moved, or its speed changed: whatever was waited for before no longer holds. */
    fun set() {
        wait?.cancel()
        wait = null
        val left = untilTheEnd() ?: return
        if (!left.isPositive()) return onEnd()
        wait =
            scope.launch {
                delay(left)
                set()
            }
    }
}
