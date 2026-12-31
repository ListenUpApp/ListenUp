package com.calypsan.listenup.client.features.rest

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

// Every length here is in dots of a 1920 by 1080 screen, and every place a function of the seconds since the screen
// began to rest: whoever draws it reads a place each frame and never rounds it, or it would move in hops.

internal const val SCREEN_WIDTH = 1920.0
internal const val SCREEN_HEIGHT = 1080.0

/** How far everything in front stays from the edges, which some televisions cut off. */
internal const val SAFE_ACROSS = 96.0
internal const val SAFE_DOWN = 54.0

/** The golden ratio, the number furthest from any fraction: a path this much slower down than across takes days to close. */
private const val GOLDEN = 1.618

internal data class Place(
    val x: Double,
    val y: Double,
)

/** How close to its edges a drift comes. Just under 1, which rounds its turns off. */
private const val TURNS_BEFORE = 0.9985

/**
 * Where something that drifts stands after [travelled], in [room] to move. It goes there and back at one pace, and its
 * turns are rounded off, so that it never seems to stop or to bounce.
 *
 * @param start Where on its way, there and back, it begins: from 0 to 1.
 */
internal fun driftedTo(
    travelled: Double,
    room: Double,
    start: Double,
): Double = if (room <= 0) 0.0 else room * acos(TURNS_BEFORE * cos(2 * PI * (start + travelled / (2 * room)))) / PI

private const val FRONT_PACE = 12.0

/** Where the cover and its words stand, given how [wide] and [tall] they are. */
internal fun frontAt(
    seconds: Double,
    wide: Double,
    tall: Double,
): Place =
    Place(
        x = SAFE_ACROSS + driftedTo(seconds * FRONT_PACE, SCREEN_WIDTH - 2 * SAFE_ACROSS - wide, start = 0.08),
        y = SAFE_DOWN + driftedTo(seconds * FRONT_PACE / GOLDEN, SCREEN_HEIGHT - 2 * SAFE_DOWN - tall, start = 0.31),
    )

/** How large the ground in a cover's colours is drawn. Larger than the screen, so that it can move under it. */
internal const val GROUND_WIDTH = 2592.0
internal const val GROUND_HEIGHT = 1458.0
private const val GROUND_PACE = 5.0

internal fun groundAt(seconds: Double): Place =
    Place(
        x = -driftedTo(seconds * GROUND_PACE, GROUND_WIDTH - SCREEN_WIDTH, start = 0.7),
        y = -driftedTo(seconds * GROUND_PACE / GOLDEN, GROUND_HEIGHT - SCREEN_HEIGHT, start = 0.2),
    )

/** After how far the wall of covers repeats. */
internal const val WALL_WIDTH = 2460.0
internal const val WALL_HEIGHT = 1640.0

/** How much of the repeated wall covers the screen wherever it stands. */
internal const val WALL_SHOWN_WIDTH = 4800.0
internal const val WALL_SHOWN_HEIGHT = 3080.0

/** The wall is tilted about its top left corner. */
internal const val WALL_TILT_DEGREES = -8.0
private const val WALL_TILT = WALL_TILT_DEGREES * PI / 180
private const val ALONG_ROWS = 14.0

/** Without a pace across the rows too, the dark between them would stay on the same lines of the screen for hours. */
private const val ACROSS_ROWS = 5.0
private const val WALL_LEFT = -160.0

/** Where the top left corner of the tilted wall stands. It always goes the same way. */
internal fun wallAt(seconds: Double): Place {
    val along = -(seconds * ALONG_ROWS % WALL_WIDTH)
    val across = -(seconds * ACROSS_ROWS % WALL_HEIGHT)
    return Place(
        x = WALL_LEFT + cos(WALL_TILT) * along - sin(WALL_TILT) * across,
        y = sin(WALL_TILT) * along + cos(WALL_TILT) * across,
    )
}

private const val STAYS = 60.0
private const val MELTS = 6.0

/** What a screen shows that holds still for those who want no motion: a picture that melts into the next every minute. */
internal data class StandingStill(
    /** The seconds at which the picture behind is taken, and those for the one that melts in over it. */
    val behind: Double,
    val over: Double,
    /** How much shows of the one over it, from 0 to 1. */
    val overShows: Double,
    /** Which of its places the front stands at, and how much of it shows. */
    val turn: Int,
    val frontShows: Double,
)

internal fun stillAt(seconds: Double): StandingStill {
    val turn = floor(seconds / (STAYS + MELTS)).toInt()
    val melted = (seconds - turn * (STAYS + MELTS) - STAYS) / MELTS
    val isEven = turn % 2 == 0
    // The two take turns, so that the one that melted in stays as it is.
    val here = if (isEven) turn else turn + 1
    val next = if (isEven) turn + 1 else turn
    return StandingStill(
        behind = takenAt(here),
        over = takenAt(next),
        overShows = if (isEven) eased(melted) else 1 - eased(melted),
        turn = if (2 * melted > 1) turn + 1 else turn,
        frontShows = if (melted < 0) 1.0 else eased(abs(2 * melted - 1)),
    )
}

/** From when on the picture melts into the next, looked at after [seconds]: no later than that while it does. */
internal fun meltsFrom(seconds: Double): Double =
    (floor(seconds / (STAYS + MELTS)) * (STAYS + MELTS) + STAYS).coerceAtLeast(seconds)

/** Far enough apart that no cover stands where another just was. */
private const val TAKEN_APART = 97.0
private const val FIRST_TAKEN = 20.0

private fun takenAt(turn: Int): Double = turn * TAKEN_APART + FIRST_TAKEN

/** Where the front stands the [turn]th time, given how [wide] and [tall] it is. */
internal fun frontStillAt(
    turn: Int,
    wide: Double,
    tall: Double,
): Place {
    val [across, down] = restingPlace(turn)
    return Place(
        x = SAFE_ACROSS + across * (SCREEN_WIDTH - 2 * SAFE_ACROSS - wide).coerceAtLeast(0.0),
        y = SAFE_DOWN + down * (SCREEN_HEIGHT - 2 * SAFE_DOWN - tall).coerceAtLeast(0.0),
    )
}

/** From 0 to 1, gently at both ends. */
internal fun eased(share: Double): Double = share.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

/** Something that goes from one amount to another, by the seconds of the screen's own clock. */
internal data class Fade(
    val from: Double,
    val to: Double,
    val began: Double = 0.0,
    val lasts: Double = 0.0,
) {
    val ends: Double get() = began + lasts

    fun at(seconds: Double): Double = if (seconds >= ends) to else from + (to - from) * eased((seconds - began) / lasts)

    fun movesFrom(seconds: Double): Double = if (seconds < ends) seconds else NEVER

    /** From wherever it is at [seconds] on to [next]. */
    fun turnedTo(
        next: Double,
        seconds: Double,
        lasts: Double,
    ): Fade = Fade(from = at(seconds), to = next, began = seconds, lasts = lasts)
}

/** What the book in front does, which decides how dark the screen is. */
internal enum class RestingMood(
    /** How long the light takes to change to it. */
    val settlesIn: Double,
) {
    PLAYING(settlesIn = 3.0),
    PAUSED(settlesIn = 1.0),

    /** The sleep timer pauses the book within a minute. */
    LAST_MINUTE(settlesIn = 1.0),
}

private const val PAUSED_SHEET = 0.5
private const val PAUSED_WORDS = 0.8
private const val DIMS_FOR = 57.0
private const val GOES_OUT_IN = 3.0
private const val DIM_SHEET = 0.94
private const val DIM_WORDS = 0.4

/** How dark the black sheet over the picture is, and how much shows of the words above it, from 0 to 1. */
internal data class RestingLight(
    val mood: RestingMood,
    val since: Double = 0.0,
    private val sheetBefore: Double = 0.0,
    private val wordsBefore: Double = 1.0,
) {
    fun sheetAt(seconds: Double): Double = settled(sheetBefore, sheetOf(seconds - since), seconds)

    fun wordsAt(seconds: Double): Double = settled(wordsBefore, wordsOf(seconds - since), seconds)

    fun movesFrom(seconds: Double): Double {
        val lasts = if (mood == RestingMood.LAST_MINUTE) DIMS_FOR + GOES_OUT_IN else mood.settlesIn
        return if (seconds < since + lasts) seconds else NEVER
    }

    /** On from here in another [mood]. */
    fun turned(
        mood: RestingMood,
        seconds: Double,
    ): RestingLight =
        if (mood == this.mood) {
            this
        } else {
            RestingLight(mood = mood, since = seconds, sheetBefore = sheetAt(seconds), wordsBefore = wordsAt(seconds))
        }

    private fun settled(
        before: Double,
        after: Double,
        seconds: Double,
    ) = before + (after - before) * eased((seconds - since) / mood.settlesIn)

    private fun sheetOf(passed: Double) =
        when (mood) {
            RestingMood.PLAYING -> 0.0
            RestingMood.PAUSED -> PAUSED_SHEET
            RestingMood.LAST_MINUTE -> DIM_SHEET * eased(passed / DIMS_FOR) + (1 - DIM_SHEET) * goneOut(passed)
        }

    private fun wordsOf(passed: Double) =
        when (mood) {
            RestingMood.PLAYING -> {
                1.0
            }

            RestingMood.PAUSED -> {
                PAUSED_WORDS
            }

            RestingMood.LAST_MINUTE -> {
                (1 - (1 - DIM_WORDS) * (passed / DIMS_FOR).coerceIn(0.0, 1.0)) *
                    (1 - goneOut(passed))
            }
        }

    private fun goneOut(passed: Double) = eased((passed - DIMS_FOR) / GOES_OUT_IN)
}
