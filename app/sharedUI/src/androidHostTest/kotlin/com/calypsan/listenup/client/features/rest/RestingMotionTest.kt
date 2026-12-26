package com.calypsan.listenup.client.features.rest

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeBetween
import io.kotest.matchers.shouldBe

class RestingMotionTest :
    FunSpec({
        test("a drifting picture turns round at the edges and never leaves the screen") {
            driftedTo(travelled = 0f, room = 100f, start = 0f) shouldBe 0f
            driftedTo(travelled = 100f, room = 100f, start = 0f) shouldBe (100f plusOrMinus 0.01f)
            driftedTo(travelled = 150f, room = 100f, start = 0f) shouldBe (50f plusOrMinus 0.01f)
            repeat(5_000) { driftedTo(it * 7.3f, room = 833f, start = 0.13f).shouldBeBetween(0f, 833f, 0.01f) }
        }

        test("it stays put where there is no room") { driftedTo(500f, room = 0f, start = 0.3f) shouldBe 0f }

        test("over a night it is everywhere about as often") {
            val visits = IntArray(10)
            repeat(28_800) { visits[(driftedTo(it * DRIFT_ACROSS, 700f, 0.13f) / 70.01f).toInt()]++ }
            visits.max() shouldBeLessThan visits.min() * 11 / 10
        }

        test("three covers at a time, a new one every quarter of a minute") {
            passingCovers(1f).map { it.number } shouldContainExactly [0]
            passingCovers(100f).map { it.number } shouldContainExactly [6, 5, 4]
        }

        test("a cover comes out of the dark and goes back into it") {
            passingCovers(15f).first { it.number == 1 }.alpha shouldBe 0f
            passingCovers(35f).first { it.number == 1 }.alpha shouldBe 1f
            passingCovers(59.9f).first { it.number == 1 }.alpha shouldBe (0f plusOrMinus 0.01f)
        }

        test("a pale cover is turned down more than a dark one") {
            dimmed(light = 0.9f) shouldBe (0.233f plusOrMinus 0.001f)
            dimmed(light = 0.1f) shouldBe 0.5f
            dimmed(light = 0f) shouldBe 0.5f
        }
    })
