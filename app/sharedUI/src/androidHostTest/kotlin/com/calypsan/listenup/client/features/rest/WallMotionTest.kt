package com.calypsan.listenup.client.features.rest

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeBetween
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val WIDE = 620.0
private const val TALL = 640.0
private const val NIGHT = 28_800

/** The same values stand in the Apple TV app's tests, so that both televisions move alike. */
class WallMotionTest :
    FunSpec({
        infix fun Double.shouldBeAbout(expected: Double) = this shouldBe (expected plusOrMinus 0.0001)

        fun Place.shouldBeAbout(
            x: Double,
            y: Double,
        ) {
            this.x shouldBeAbout x
            this.y shouldBeAbout y
        }

        test("a drift goes there and back, and turns just short of the edges") {
            driftedTo(travelled = 0.0, room = 100.0, start = 0.0) shouldBeAbout 1.7437
            driftedTo(travelled = 50.0, room = 100.0, start = 0.0) shouldBeAbout 50.0
            driftedTo(travelled = 100.0, room = 100.0, start = 0.0) shouldBeAbout 98.2563
            driftedTo(travelled = 150.0, room = 100.0, start = 0.0) shouldBeAbout 50.0
            driftedTo(travelled = 12_345.6, room = 1108.0, start = 0.08) shouldBeAbout 772.7414
            driftedTo(travelled = 500.0, room = 0.0, start = 0.3) shouldBe 0.0
        }

        test("where everything stands after a minute, an hour and a night") {
            wallAt(0.0).shouldBeAbout(-160.0, 0.0)
            wallAt(60.0).shouldBeAbout(-1033.5771, -180.1750)
            wallAt(3_600.0).shouldBeAbout(-1570.9986, -1417.4212)
            wallAt(28_800.0).shouldBeAbout(-2542.1036, -998.1896)
            groundAt(60.0).shouldBeAbout(-103.8110, -336.1131)
            groundAt(28_800.0).shouldBeAbout(-211.4117, -58.3799)
            frontAt(60.0, WIDE, TALL).shouldBeAbout(992.5038, 68.3766)
            frontAt(28_800.0, WIDE, TALL).shouldBeAbout(179.5049, 61.7310)
        }

        test("nothing ever hops: a sixtieth of a second moves it by a part of a pixel, except where the wall repeats") {
            repeat(NIGHT * 6) { tenth ->
                val now = tenth / 6.0 + 0.003
                val next = now + 1 / 60.0
                hypot(frontAt(next, WIDE, TALL).x - frontAt(now, WIDE, TALL).x, 0.0) shouldBeLessThan 0.21
                abs(groundAt(next).x - groundAt(now).x) shouldBeLessThan 0.09
                val moved = abs(wallAt(next).x - wallAt(now).x)
                if (moved > 0.3) moved.shouldBeBetween(200.0, 2_500.0, 0.0)
            }
        }

        test("the front stays clear of the edges, and the picture behind covers all of the screen, all night") {
            val tilt = WALL_TILT_DEGREES * PI / 180
            repeat(NIGHT) { second ->
                val seconds = second.toDouble()
                val [x, y] = frontAt(seconds, WIDE, TALL)
                x.shouldBeBetween(SAFE_ACROSS, SCREEN_WIDTH - SAFE_ACROSS - WIDE, 0.0)
                y.shouldBeBetween(SAFE_DOWN, SCREEN_HEIGHT - SAFE_DOWN - TALL, 0.0)
                val ground = groundAt(seconds)
                ground.x.shouldBeBetween(SCREEN_WIDTH - GROUND_WIDTH, 0.0, 0.0)
                ground.y.shouldBeBetween(SCREEN_HEIGHT - GROUND_HEIGHT, 0.0, 0.0)
                val wall = wallAt(seconds)
                for (cornerX in [0.0, SCREEN_WIDTH]) {
                    for (cornerY in [0.0, SCREEN_HEIGHT]) {
                        val right = cornerX - wall.x
                        val below = cornerY - wall.y
                        withClue("corner $cornerX, $cornerY after $second seconds") {
                            (cos(tilt) * right + sin(tilt) * below).shouldBeBetween(0.0, WALL_SHOWN_WIDTH, 0.0)
                            (cos(tilt) * below - sin(tilt) * right).shouldBeBetween(0.0, WALL_SHOWN_HEIGHT, 0.0)
                        }
                    }
                }
            }
        }

        test("over a night the front is everywhere about as often") {
            val visits = IntArray(10)
            repeat(NIGHT) { second ->
                val share = (frontAt(second.toDouble(), WIDE, TALL).x - SAFE_ACROSS) / (SCREEN_WIDTH - 2 * SAFE_ACROSS - WIDE)
                visits[(share * 10).toInt()]++
            }
            visits.max() shouldBeLessThan visits.min() * 5 / 4
        }

        test("a cover too tall for the screen stays at its top") {
            frontAt(500.0, WIDE, tall = 1_200.0).y shouldBe SAFE_DOWN
            frontStillAt(turn = 3, WIDE, tall = 1_200.0).y shouldBe SAFE_DOWN
        }

        test("without motion a picture stands for a minute, melts for six seconds, and stands again") {
            stillAt(0.0) shouldBe StandingStill(behind = 20.0, over = 117.0, overShows = 0.0, turn = 0, frontShows = 1.0)
            stillAt(59.9) shouldBe stillAt(0.0)
            stillAt(63.0) shouldBe StandingStill(behind = 20.0, over = 117.0, overShows = 0.5, turn = 0, frontShows = 0.0)
            stillAt(66.0) shouldBe StandingStill(behind = 214.0, over = 117.0, overShows = 1.0, turn = 1, frontShows = 1.0)
            stillAt(125.0) shouldBe stillAt(66.0)
            frontStillAt(turn = 0, WIDE, TALL).shouldBeAbout(650.0, 164.6667)
        }

        test("without motion it is known when something moves next") {
            meltsFrom(0.0) shouldBe 60.0
            meltsFrom(59.9) shouldBe 60.0
            meltsFrom(63.0) shouldBe 63.0
            meltsFrom(66.0) shouldBe 126.0
            val light = RestingLight(RestingMood.PLAYING).turned(RestingMood.LAST_MINUTE, seconds = 100.0)
            light.movesFrom(159.0) shouldBe 159.0
            light.movesFrom(160.0) shouldBe NEVER
            light.turned(RestingMood.PAUSED, seconds = 200.0).movesFrom(201.0) shouldBe NEVER
        }

        test("the last minute goes dark without a step, and the words last a little longer") {
            val light = RestingLight(RestingMood.PLAYING).turned(RestingMood.LAST_MINUTE, seconds = 100.0)
            light.sheetAt(100.0) shouldBe 0.0
            light.wordsAt(100.0) shouldBe 1.0
            light.sheetAt(130.0) shouldBeAbout 0.5071
            light.wordsAt(130.0) shouldBeAbout 0.6842
            light.sheetAt(157.0) shouldBeAbout 0.94
            light.wordsAt(157.0) shouldBeAbout 0.4
            light.sheetAt(160.0) shouldBeAbout 1.0
            light.wordsAt(4_000.0) shouldBeAbout 0.0
        }

        test("from one mood to another the light begins where it was") {
            val dark = RestingLight(RestingMood.PLAYING).turned(RestingMood.LAST_MINUTE, seconds = 0.0)
            val extended = dark.turned(RestingMood.PLAYING, seconds = 30.0)
            extended.sheetAt(30.0) shouldBeAbout dark.sheetAt(30.0)
            extended.sheetAt(31.5) shouldBeAbout dark.sheetAt(30.0) / 2
            extended.sheetAt(33.0) shouldBe 0.0
            val paused = extended.turned(RestingMood.PAUSED, seconds = 40.0)
            paused.sheetAt(41.0) shouldBe 0.5
            paused.wordsAt(41.0) shouldBeAbout 0.8
        }

        test("a fade that is turned round goes on from where it is") {
            val coming = Fade(from = 0.0, to = 1.0, lasts = 2.0)
            coming.at(1.0) shouldBe 0.5
            val going = coming.turnedTo(0.0, seconds = 1.0, lasts = 1.0)
            going.at(1.0) shouldBe 0.5
            going.at(2.0) shouldBe 0.0
        }
    })
