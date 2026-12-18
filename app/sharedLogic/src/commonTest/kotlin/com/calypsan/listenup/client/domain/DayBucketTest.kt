package com.calypsan.listenup.client.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class DayBucketTest :
    FunSpec({
        test("a weekday from Monday (1) to Sunday (7) is accepted") {
            DayBucket(dayOffsetFromToday = 0, totalSeconds = 0L, isoDayOfWeek = 1).isoDayOfWeek shouldBe 1
            DayBucket(dayOffsetFromToday = 0, totalSeconds = 0L, isoDayOfWeek = 7).isoDayOfWeek shouldBe 7
        }

        test("a weekday outside 1..7 is refused") {
            shouldThrow<IllegalArgumentException> { DayBucket(dayOffsetFromToday = 0, totalSeconds = 0L, isoDayOfWeek = 0) }
            shouldThrow<IllegalArgumentException> { DayBucket(dayOffsetFromToday = 0, totalSeconds = 0L, isoDayOfWeek = 8) }
        }
    })
