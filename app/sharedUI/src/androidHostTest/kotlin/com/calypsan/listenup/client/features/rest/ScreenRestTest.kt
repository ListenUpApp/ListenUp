package com.calypsan.listenup.client.features.rest

import androidx.compose.ui.input.key.Key
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ScreenRestTest :
    FunSpec({
        test("the screen rests once nobody has pressed anything for long enough") {
            runTest {
                val rest = ScreenRest()
                backgroundScope.launch { rest.watch(2.minutes) }
                advanceTimeBy(119.seconds)
                rest.touched()
                advanceTimeBy(119.seconds)
                rest.isResting shouldBe false
                advanceTimeBy(2.seconds)
                rest.isResting shouldBe true
            }
        }

        test("once woken it rests again after the same time") {
            runTest {
                val rest = ScreenRest()
                backgroundScope.launch { rest.watch(2.minutes) }
                advanceTimeBy(3.minutes)
                rest.wake()
                runCurrent()
                rest.isResting shouldBe false
                advanceTimeBy(3.minutes)
                rest.isResting shouldBe true
            }
        }

        test("it rests only once its pictures are made, and a press meanwhile calls it off") {
            runTest {
                val rest = ScreenRest()
                backgroundScope.launch { rest.watch(2.minutes) { delay(8.seconds) } }
                advanceTimeBy(125.seconds)
                rest.isResting shouldBe false
                rest.touched()
                advanceTimeBy(10.seconds)
                rest.isResting shouldBe false
                advanceTimeBy(2.minutes)
                rest.isResting shouldBe true
            }
        }

        test("any key wakes it and does nothing else, except play and pause; the volume leaves it alone") {
            RestKey.of(Key.DirectionCenter) shouldBe RestKey.ANY_OTHER
            RestKey.of(Key.MediaNext) shouldBe RestKey.ANY_OTHER
            RestKey.of(Key.MediaPlayPause) shouldBe RestKey.PLAY_PAUSE
            RestKey.of(Key.VolumeUp) shouldBe RestKey.VOLUME
        }

        test("over an hour the picture stands in every ninth of the screen about as often") {
            val places = (0 until 135).map(::restingPlace)
            val ninths = places.groupingBy { [x, y] -> (x * 3).toInt() to (y * 3).toInt() }.eachCount()
            ninths.size shouldBe 9
            ninths.values.all { it in 11..19 } shouldBe true
        }
    })
