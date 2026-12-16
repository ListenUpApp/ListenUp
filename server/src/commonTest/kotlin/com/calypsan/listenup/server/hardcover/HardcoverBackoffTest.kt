package com.calypsan.listenup.server.hardcover

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

class HardcoverBackoffTest :
    FunSpec({
        val base = 30.seconds
        val cap = 1.hours

        test("a first throttle honours a longer Retry-After") {
            throttleWait(retryAfterMs = 120_000L, attempt = 1, base = base, cap = cap) shouldBe 120.seconds
        }

        test("a short Retry-After never undercuts the back-off") {
            throttleWait(retryAfterMs = 1_000L, attempt = 1, base = base, cap = cap) shouldBe 30.seconds
            throttleWait(retryAfterMs = 1_000L, attempt = 4, base = base, cap = cap) shouldBe 240.seconds
        }

        test("repeated throttles reach the cap") {
            throttleWait(retryAfterMs = 1_000L, attempt = 8, base = base, cap = cap) shouldBe 1.hours
        }

        test("no Retry-After is plain exponential back-off") {
            throttleWait(retryAfterMs = null, attempt = 2, base = base, cap = cap) shouldBe 60.seconds
        }
    })
