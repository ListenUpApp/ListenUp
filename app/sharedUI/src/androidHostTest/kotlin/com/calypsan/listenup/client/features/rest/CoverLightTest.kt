package com.calypsan.listenup.client.features.rest

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.math.abs

private const val BLACK = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val SIDE = 100

class CoverLightTest :
    FunSpec({
        /** Bars of [bar] dots [above] and [below], and beside, round something that is never even. */
        fun cover(
            above: Int = 0,
            below: Int = 0,
            left: Int = 0,
            right: Int = 0,
            bar: Int = BLACK,
        ) = Dots(
            IntArray(SIDE * SIDE) { dot ->
                val x = dot % SIDE
                val y = dot / SIDE
                val isBar = y < above || y >= SIDE - below || x < left || x >= SIDE - right
                if (isBar) bar else BLACK or (x * 97 + y * 61) % 256 * 0x010203
            },
            SIDE,
            SIDE,
        )

        test("the bars above and below a wide cover are cut off, and those beside a tall one") {
            withoutBars(cover(above = 22, below = 21)) shouldBe Cut(0, 22, SIDE, 79)
            withoutBars(cover(left = 15, right = 15, bar = WHITE)) shouldBe Cut(15, 0, 85, SIDE)
        }

        test("bars that a compressed picture made a little uneven are bars") {
            val dots = cover(above = 22, below = 22)
            dots.colours[3 * SIDE + 40] = 0xFF070707.toInt()
            withoutBars(dots) shouldBe Cut(0, 22, SIDE, 78)
        }

        test("what was drawn that way is left alone") {
            val whole = Cut(0, 0, SIDE, SIDE)
            withoutBars(cover()) shouldBe whole
            withoutBars(cover(above = 20)) shouldBe whole
            withoutBars(cover(above = 30, below = 10)) shouldBe whole
            withoutBars(cover(above = 20, below = 20, left = 20, right = 20, bar = WHITE)) shouldBe whole
            withoutBars(Dots(IntArray(SIDE * SIDE) { WHITE }, SIDE, SIDE)) shouldBe whole
        }

        test("a red cover is brighter than its luma says") {
            lightOf(Dots(IntArray(4) { WHITE }, 2, 2)) shouldBe (1.0 plusOrMinus 0.0001)
            lightOf(Dots(IntArray(4) { 0xFFFF0000.toInt() }, 2, 2)) shouldBe (0.8 plusOrMinus 0.0001)
        }

        test("every cover gives about the same light, within what still shows it") {
            Dimming.FRONT.of(0.48) shouldBe (0.5 plusOrMinus 0.0001)
            Dimming.FRONT.of(0.0) shouldBe 0.62
            Dimming.WALL.of(0.46) shouldBe (0.25 plusOrMinus 0.0001)
            Dimming.WALL.of(1.0) shouldBe (0.115 plusOrMinus 0.0001)
        }

        test("the ground is dark and as bright for every cover, keeps the colours' sides, and has no edge in it") {
            val halves =
                IntArray(SEED_SIDE * SEED_SIDE) {
                    if (it % SEED_SIDE < SEED_SIDE / 2) 0xFFE08030.toInt() else 0xFF3060D0.toInt()
                }
            val ground = Dots(groundOf(Dots(halves, SEED_SIDE, SEED_SIDE)), GROUND_DOTS_WIDE, GROUND_DOTS_TALL)

            fun red(at: Int) = ground.colours[at] shr 16 and 0xFF

            fun blue(at: Int) = ground.colours[at] and 0xFF
            val luma =
                ground.colours.map {
                    0.2126 * (it shr 16 and 0xFF) + 0.7152 * (it shr 8 and 0xFF) + 0.0722 * (it and 0xFF)
                }
            luma.average() / 255 shouldBe (0.095 plusOrMinus 0.005)
            val middle = GROUND_DOTS_TALL / 2 * GROUND_DOTS_WIDE
            blue(middle + 20) shouldBeLessThan red(middle + 20)
            red(middle + GROUND_DOTS_WIDE - 20) shouldBeLessThan blue(middle + GROUND_DOTS_WIDE - 20)
            for (x in 1 until GROUND_DOTS_WIDE) abs(red(middle + x) - red(middle + x - 1)) shouldBeLessThan 5
        }

        test("a black cover makes a black ground") {
            groundOf(Dots(IntArray(SEED_SIDE * SEED_SIDE) { BLACK }, SEED_SIDE, SEED_SIDE))
                .maxOf { it and 0xFF } shouldBeLessThan 3
        }
    })
