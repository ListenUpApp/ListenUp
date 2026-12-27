package com.calypsan.listenup.client.features.rest

/** How fast a resting picture moves, in dp a second. */
internal const val DRIFT_ACROSS = 5.5f

/**
 * Slower down than across by the golden ratio, the number furthest from any fraction, so the path takes days to come
 * round to where it began.
 */
internal const val DRIFT_DOWN = DRIFT_ACROSS / 1.618f

private const val HALFWAY = 0.5f

/**
 * Where something that drifts stands after [travelled], in [room] to move, both in the same unit. It turns round at
 * the edges and keeps its pace there: lingering would light them longer than the rest.
 *
 * @param start Where on its way, there and back, it begins: from 0 to 1.
 */
internal fun driftedTo(
    travelled: Float,
    room: Float,
    start: Float,
): Float {
    if (room <= 0f) return 0f
    val way = (start + travelled / (2 * room)) % 1f
    return room * if (way < HALFWAY) 2 * way else 2 - 2 * way
}

/** One cover among those that come and go while nothing plays. */
internal data class PassingCover(
    /** Counts up from 0 as they come. */
    val number: Int,
    /** From 0 to 1, over the room there is. */
    val across: Float,
    val down: Float,
    /** How far through its stay it is, from 0 to 1. */
    val passed: Float,
    val alpha: Float,
) {
    /** They pass each other: one goes down as the next goes up. */
    val slide: Float get() = if (number % 2 == 1) passed else 1 - passed
}

private const val STAY = 45f
private const val EVERY = 15f
private const val FADE = 6f

/**
 * The covers on the screen [seconds] after it began to rest: a new one every quarter of a minute, three at a time.
 * Steps of the golden ratio across, and of its [relative in two dimensions](https://en.wikipedia.org/wiki/Plastic_ratio)
 * down, keep any three apart and in time light every place alike.
 */
internal fun passingCovers(seconds: Float): List<PassingCover> {
    val latest = (seconds / EVERY).toInt()
    return (latest downTo maxOf(0, latest - 2)).mapNotNull { number ->
        val age = seconds - number * EVERY
        if (age >= STAY) return@mapNotNull null
        PassingCover(
            number = number,
            across = (number * 0.381966f + 0.2f) % 1f,
            down = (number * 0.7548777f + 0.5f) % 1f,
            passed = age / STAY,
            alpha = eased(age / FADE) * eased((STAY - age) / FADE),
        )
    }
}

private fun eased(share: Float): Float = share.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

private const val USUAL_DIM = 0.35f
private const val LEAST_DIM = 0.2f
private const val MOST_DIM = 0.5f

/** The light a cover may give, from 0 to 1. */
private const val LIGHT = 0.21f
private const val ALMOST_BLACK = 0.01f

/**
 * How much of a cover shows on a resting screen. A pale one is turned down more, so none is brighter than another.
 *
 * @param light How bright the cover is, from 0 to 1, or null when that isn't known.
 */
internal fun dimmed(light: Float?): Float =
    if (light == null) USUAL_DIM else (LIGHT / light.coerceAtLeast(ALMOST_BLACK)).coerceIn(LEAST_DIM, MOST_DIM)
