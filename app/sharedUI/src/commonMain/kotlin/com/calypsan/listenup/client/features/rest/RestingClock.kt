package com.calypsan.listenup.client.features.rest

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** That nothing moves until something changes. */
internal const val NEVER = Double.POSITIVE_INFINITY

private const val NANOS = 1e9

/**
 * The time on a resting screen. It ticks with every frame while something moves, and stands while nothing does: a
 * television that shows the same picture for a minute, or the dark all night, has nothing to draw.
 */
@Stable
internal class RestingClock {
    private val latest = mutableDoubleStateOf(0.0)
    private val movers = mutableStateListOf<(Double) -> Double>()
    private var firstFrame: Long? = null

    /** Since the screen began to rest, as of the last frame that was asked for. Older than that while nothing moves. */
    val seconds: Double get() = latest.doubleValue

    /** [seconds], brought up to date first. */
    suspend fun now(): Double =
        withInfiniteAnimationFrameNanos { frame ->
            val first = firstFrame ?: frame.also { firstFrame = it }
            ((frame - first) / NANOS).also { latest.doubleValue = it }
        }

    /** Waits until [moment], to which something has to move. */
    suspend fun reach(moment: Double) {
        val _ = snapshotFlow { seconds }.first { it >= moment }
    }

    /** @param from Given the time, from when on something moves: [NEVER], or no later than that time if it does now. */
    fun add(from: (Double) -> Double) {
        movers += from
    }

    fun remove(from: (Double) -> Double) {
        movers -= from
    }

    private fun movesFrom(): Double = movers.minOfOrNull { it(seconds) } ?: NEVER

    /** Ticks for as long as it is not cancelled. */
    suspend fun run() {
        while (true) {
            val next = movesFrom()
            if (next > seconds) {
                val _ =
                    withTimeoutOrNull((next - seconds).seconds) { snapshotFlow { movesFrom() }.first { it != next } }
            }
            val _ = now()
        }
    }
}

/** Keeps [clock] ticking from the moment on that [from] gives for a time, as [RestingClock.add] says. */
@Composable
internal fun Moves(
    clock: RestingClock,
    from: (Double) -> Double,
) {
    val latest by rememberUpdatedState(from)
    DisposableEffect(clock) {
        val mover = { seconds: Double -> latest(seconds) }
        clock.add(mover)
        onDispose { clock.remove(mover) }
    }
}

/** Lets [clock] tick while this is on the screen. */
@Composable
internal fun Runs(clock: RestingClock) {
    LaunchedEffect(clock) { clock.run() }
}
