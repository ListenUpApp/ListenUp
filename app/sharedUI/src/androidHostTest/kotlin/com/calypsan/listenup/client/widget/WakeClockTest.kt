package com.calypsan.listenup.client.widget

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class WakeClockTest :
    FunSpec({
        test("a tap that woke ListenUp has already spent the time the process took to start") {
            WakeClock(processStartedAt = { 10_000 }, now = { 12_000 }).spentStarting() shouldBe 2.seconds
        }

        test("a tap that found ListenUp running has spent nothing, however young the process") {
            val clock = WakeClock(processStartedAt = { 10_000 }, now = { 12_000 })
            clock.settle()
            clock.spentStarting() shouldBe Duration.ZERO
        }
    })
