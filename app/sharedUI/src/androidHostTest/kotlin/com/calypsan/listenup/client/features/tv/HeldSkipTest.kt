package com.calypsan.listenup.client.features.tv

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

private const val MINUTE = 60_000L

/** Leaning on Left or Right in the player. */
class HeldSkipTest :
    FunSpec({
        val chapter = ChapterSpan(startMs = 10 * MINUTE, endMs = 40 * MINUTE)

        test("it goes on by the same amount four times a second, and twice as fast after two seconds") {
            heldSkipTarget(fromMs = 12 * MINUTE, stepMs = 30_000, heldFor = 1.seconds, chapter = chapter) shouldBe 14 * MINUTE
            heldSkipTarget(fromMs = 12 * MINUTE, stepMs = 30_000, heldFor = 2.seconds, chapter = chapter) shouldBe 16 * MINUTE
            heldSkipTarget(fromMs = 12 * MINUTE, stepMs = 30_000, heldFor = 3.seconds, chapter = chapter) shouldBe 20 * MINUTE
        }

        test("it stops at either end of the chapter") {
            heldSkipTarget(fromMs = 12 * MINUTE, stepMs = 30_000, heldFor = 60.seconds, chapter = chapter) shouldBe
                40 * MINUTE - 1_000
            heldSkipTarget(fromMs = 12 * MINUTE, stepMs = -10_000, heldFor = 60.seconds, chapter = chapter) shouldBe
                10 * MINUTE
        }

        fun TestScope.held(seeks: MutableList<Long>) =
            HeldSkip(backgroundScope, positionMs = { 12 * MINUTE }, seek = { seeks += it })

        test("a press alone goes nowhere further") {
            runTest {
                val seeks = mutableListOf<Long>()
                val skip = held(seeks)
                skip.pressed(stepMs = 30_000, chapter = chapter) shouldBe true
                advanceTimeBy(300.milliseconds)
                skip.targetMs shouldBe null
                skip.released()
                advanceTimeBy(5.seconds)
                seeks shouldBe []
            }
        }

        test("held, it runs ahead and the book follows once, when the key is let go") {
            runTest {
                val seeks = mutableListOf<Long>()
                val skip = held(seeks)
                skip.pressed(stepMs = 30_000, chapter = chapter)
                skip.pressed(stepMs = 30_000, chapter = chapter) shouldBe false
                advanceTimeBy(1_300.milliseconds)
                skip.targetMs shouldBe 14 * MINUTE
                seeks shouldBe []
                skip.released()
                skip.targetMs shouldBe null
                seeks shouldContainExactly [14 * MINUTE]
            }
        }
    })
