package com.calypsan.listenup.web.features.listeninghistory

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** Where each day of a history lies before it is drawn, and which days a screen needs. */
class DayLayoutTest :
    FunSpec({
        fun days(vararg dates: String) = dates.map { day(it, [sitting(it)]) }

        test("days are grouped by month, and every month but today's is headed") {
            monthRuns(days(TODAY, "2026-12-15", "2026-11-28", "2025-11-02"), TODAY) shouldBe
                [
                    MonthRun("2026-12", first = 0, last = 1, isHeaded = false),
                    MonthRun("2026-11", first = 2, last = 2, isHeaded = true),
                    MonthRun("2025-11", first = 3, last = 3, isHeaded = true),
                ]
        }

        test("each day starts where the one before it ends, after any heading") {
            val days = days(TODAY, "2026-12-15", "2026-11-28")
            val offsets = DayOffsets(monthRuns(days, TODAY), days, headingHeight = 40.0) { 100.0 }

            days.indices.map(offsets::top) shouldBe [0.0, 100.0, 240.0]
            offsets.total shouldBe 340.0
        }

        test("a window holds every day that reaches into it, and never nothing") {
            val days = longHistory(count = 10)
            val offsets = DayOffsets(monthRuns(days, TODAY), days, headingHeight = 0.0) { 100.0 }

            offsets.windowOver(top = -800.0, bottom = 250.0) shouldBe DayWindow(0, 3)
            offsets.windowOver(top = 250.0, bottom = 500.0) shouldBe DayWindow(2, 5)
            offsets.windowOver(top = 5_000.0, bottom = 6_000.0) shouldBe DayWindow(9, 10)
        }

        test("a drawn day keeps its measured height, and tells the others how far off the estimates are") {
            val [seen, unseen] = days(TODAY, "2026-12-15")
            val heights = DayHeights()
            val estimate = heights.of(unseen)

            heights.atWidth(400.0)
            heights.record(mapOf(seen to estimate * 2), heading = null)

            heights.of(seen) shouldBe estimate * 2
            heights.of(unseen) shouldBe estimate * 2
        }

        test("another width forgets what was measured, and the same width does not") {
            val [seen] = days(TODAY)
            val heights = DayHeights()
            val estimate = heights.of(seen)
            heights.atWidth(400.0)
            heights.record(mapOf(seen to 500.0), heading = null)

            heights.atWidth(400.0)
            heights.of(seen) shouldBe 500.0
            heights.atWidth(300.0)
            heights.of(seen) shouldBe estimate
        }
    })
