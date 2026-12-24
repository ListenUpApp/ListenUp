package com.calypsan.listenup.client.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDate

class DayBucketTest :
    FunSpec({
        test("a bucket's weekday is its date's, from Monday (1) to Sunday (7)") {
            DayBucket(dayOffsetFromToday = 0, totalSeconds = 0L, date = "2026-12-14").isoDayOfWeek shouldBe 1
            DayBucket(dayOffsetFromToday = 0, totalSeconds = 0L, date = "2026-12-20").isoDayOfWeek shouldBe 7
        }

        test("a date that is not one is refused") {
            shouldThrow<IllegalArgumentException> { DayBucket(dayOffsetFromToday = 0, totalSeconds = 0L, date = "Monday") }
        }

        test("an empty week is stamped day by day back from today, across a month") {
            zeroWeek(LocalDate(2026, 12, 2)).map { it.date } shouldBe
                ["2026-12-02", "2026-12-01", "2026-11-30", "2026-11-29", "2026-11-28", "2026-11-27", "2026-11-26"]
        }
    })
