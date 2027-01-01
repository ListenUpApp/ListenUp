package com.calypsan.listenup.client.features.rest

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe

class RestingMotionTest :
    FunSpec({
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
