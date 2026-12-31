package com.calypsan.listenup.client.features.rest

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.random.Random

private const val BYTE = 0xFF
private const val GREEN_AT = 8
private const val RED_AT = 16
private const val OPAQUE = BYTE shl 24
private const val BRIGHTEST = 255.0

private val Int.red get() = this shr RED_AT and BYTE
private val Int.green get() = this shr GREEN_AT and BYTE
private val Int.blue get() = this and BYTE

/** A picture's dots, row by row, each as 0xAARRGGBB. */
internal class Dots(
    val colours: IntArray,
    val width: Int,
    val height: Int,
) {
    /** Whether [row] is of one colour, that of the row [like]. */
    fun isEvenRow(
        row: Int,
        like: Int,
    ): Boolean = (0 until width).all { colours[row * width + it] isLike colours[like * width] }

    /** Whether [column] is of one colour, that of the column [like]. */
    fun isEvenColumn(
        column: Int,
        like: Int,
    ): Boolean = (0 until height).all { colours[it * width + column] isLike colours[like] }
}

/** Part of a picture, from [left] and [top] to before [right] and [bottom]. */
internal data class Cut(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

private const val RED_LUMA = 0.2126
private const val GREEN_LUMA = 0.7152
private const val BLUE_LUMA = 0.0722

/** How much each colour adds to how bright something looks ([sRGB](https://www.w3.org/TR/WCAG22/#dfn-relative-luminance)). */
private fun luma(
    red: Double,
    green: Double,
    blue: Double,
) = RED_LUMA * red + GREEN_LUMA * green + BLUE_LUMA * blue

/** One strong colour looks brighter than its share in [luma] says. */
private const val STRONGEST = 0.8

/** How bright a picture looks, from 0 to 1. */
internal fun lightOf(dots: Dots): Double {
    var red = 0L
    var green = 0L
    var blue = 0L
    for (colour in dots.colours) {
        red += colour.red
        green += colour.green
        blue += colour.blue
    }
    val all = dots.colours.size * BRIGHTEST
    val means = [red / all, green / all, blue / all]
    return maxOf(luma(means[0], means[1], means[2]), STRONGEST * means.max())
}

/** Below this a cover is black, and nothing makes it brighter. */
private const val ALMOST_BLACK_COVER = 0.01

/** How much of a picture's light is let through. A pale one is turned down more, so that all give about the same. */
internal enum class Dimming(
    private val target: Double,
    private val least: Double,
    private val most: Double,
) {
    FRONT(target = 0.24, least = 0.16, most = 0.62),
    WALL(target = 0.115, least = 0.10, most = 0.42),
    ;

    /** @param light How bright the picture is, as [lightOf] tells. */
    fun of(light: Double): Double = (target / light.coerceAtLeast(ALMOST_BLACK_COVER)).coerceIn(least, most)
}

/** How far two dots of one bar may differ in any colour: a compressed picture's bars are never quite even. */
private const val ALIKE = 12

/** Bars narrower than this share of the picture may be part of it. */
private const val NARROWEST_BAR = 0.03

/** How much two bars facing each other may differ. */
private const val UNEVEN = 0.02

/**
 * [dots] without the even bars above and below a wide cover, or beside a tall one, that make it square. A cover with a
 * plain margin all round keeps it: that is how it was drawn.
 */
internal fun withoutBars(dots: Dots): Cut {
    val left = (0 until dots.width).takeWhile { dots.isEvenColumn(it, like = 0) }.size
    val top = (0 until dots.height).takeWhile { dots.isEvenRow(it, like = 0) }.size
    val whole = Cut(left = 0, top = 0, right = dots.width, bottom = dots.height)
    if (left == dots.width || top == dots.height) return whole
    val right = (dots.width - 1 downTo 0).takeWhile { dots.isEvenColumn(it, like = dots.width - 1) }.size
    val bottom = (dots.height - 1 downTo 0).takeWhile { dots.isEvenRow(it, like = dots.height - 1) }.size
    val areBarsAcross = areBars(top, bottom, dots.height)
    val areBarsDown = areBars(left, right, dots.width)
    return when {
        areBarsAcross == areBarsDown -> whole
        areBarsAcross -> whole.copy(top = top, bottom = dots.height - bottom)
        else -> whole.copy(left = left, right = dots.width - right)
    }
}

private fun areBars(
    first: Int,
    second: Int,
    of: Int,
) = minOf(first, second) >= of * NARROWEST_BAR && abs(first - second) <= of * UNEVEN

private infix fun Int.isLike(other: Int) =
    abs(red - other.red) <= ALIKE && abs(green - other.green) <= ALIKE && abs(blue - other.blue) <= ALIKE

/** The side of the tiny square a cover is made into before its colours are spread out. */
internal const val SEED_SIDE = 48
internal const val GROUND_DOTS_WIDE = 960
internal const val GROUND_DOTS_TALL = 540

private const val SEED_BLUR = 5.0
private const val SPREAD = 1.3
private const val SPREAD_REACH = 4
private const val SEED_REACH = 15
private const val MORE_COLOUR = 1.65
private const val GROUND_LIGHT = 0.095

/** Enough grain to break up the steps between dark colours, which would show as bands. */
private const val GRAIN = 1.5

/**
 * The colours of a cover, spread out until nothing of its shape is left, turned down to one light for every cover.
 *
 * @param seed The cover as [SEED_SIDE] by [SEED_SIDE] dots.
 * @return [GROUND_DOTS_WIDE] by [GROUND_DOTS_TALL] dots, a slice from the middle of the cover.
 */
internal fun groundOf(seed: Dots): IntArray {
    val spread = channels(seed).map { blurred(it) }
    saturate(spread)
    // A slice as tall for its width as the screen, from the middle of the square.
    val dotsToACell = GROUND_DOTS_WIDE / SEED_SIDE
    val above = (GROUND_DOTS_WIDE - GROUND_DOTS_TALL) / 2
    val rows = Array(GROUND_DOTS_TALL) { Weights((it + above + 0.5) / dotsToACell - 0.5) }
    val columns = Array(GROUND_DOTS_WIDE) { Weights((it + 0.5) / dotsToACell - 0.5) }
    val slices = spread.map { channel -> stretchedDown(channel, rows) }
    val light = luma(slices[0].average(), slices[1].average(), slices[2].average())
    val down = GROUND_LIGHT * BRIGHTEST / light.coerceAtLeast(1.0)
    val grain = Random(seed = 7)
    val ground = IntArray(GROUND_DOTS_WIDE * GROUND_DOTS_TALL)
    for (row in 0 until GROUND_DOTS_TALL) {
        for (column in 0 until GROUND_DOTS_WIDE) {
            val across = columns[column]
            val speck = (grain.nextDouble() + grain.nextDouble() - 1) * GRAIN
            var colour = 0
            for (slice in slices) {
                var sum = 0.0
                for (at in across.shares.indices) {
                    sum += slice[row * SEED_SIDE + cell(across.first + at)] * across.shares[at]
                }
                colour = colour shl GREEN_AT or (sum * down + speck).roundToInt().coerceIn(0, BYTE)
            }
            ground[row * GROUND_DOTS_WIDE + column] = OPAQUE or colour
        }
    }
    return ground
}

private fun channels(dots: Dots): List<DoubleArray> =
    [
        DoubleArray(dots.colours.size) { dots.colours[it].red.toDouble() },
        DoubleArray(dots.colours.size) { dots.colours[it].green.toDouble() },
        DoubleArray(dots.colours.size) { dots.colours[it].blue.toDouble() },
    ]

/** How much each cell from [first] on adds to the dot that stands [at] this place among them, as a bell curve. */
private class Weights(
    at: Double,
    blur: Double = SPREAD,
    reach: Int = SPREAD_REACH,
) {
    val first = at.toInt() - reach
    val shares: DoubleArray

    init {
        val bells = DoubleArray(2 * reach + 2) { bell((first + it - at) / blur) }
        val all = bells.sum()
        shares = DoubleArray(bells.size) { bells[it] / all }
    }
}

internal fun bell(at: Double): Double = exp(-at * at / 2)

/** Past the edges the outermost cell goes on. */
private fun cell(at: Int) = at.coerceIn(0, SEED_SIDE - 1)

private fun blurred(channel: DoubleArray): DoubleArray {
    val cells = Array(SEED_SIDE) { Weights(it.toDouble(), SEED_BLUR, SEED_REACH) }
    val down = stretchedDown(channel, cells)
    return DoubleArray(channel.size) { index ->
        val row = index / SEED_SIDE
        val across = cells[index % SEED_SIDE]
        across.shares.indices.sumOf { down[row * SEED_SIDE + cell(across.first + it)] * across.shares[it] }
    }
}

/** [channel] with a row for each of [rows]. */
private fun stretchedDown(
    channel: DoubleArray,
    rows: Array<Weights>,
): DoubleArray =
    DoubleArray(rows.size * SEED_SIDE) { index ->
        val down = rows[index / SEED_SIDE]
        val column = index % SEED_SIDE
        down.shares.indices.sumOf { channel[cell(down.first + it) * SEED_SIDE + column] * down.shares[it] }
    }

/** Makes the colours stronger in place, without making anything lighter. */
private fun saturate(channels: List<DoubleArray>) {
    val [reds, greens, blues] = channels
    for (at in reds.indices) {
        val middle = (maxOf(reds[at], greens[at], blues[at]) + minOf(reds[at], greens[at], blues[at])) / 2
        for (channel in channels) {
            channel[at] = (middle + (channel[at] - middle) * MORE_COLOUR).coerceIn(0.0, BRIGHTEST)
        }
    }
}
