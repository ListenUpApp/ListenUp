package com.calypsan.listenup.client.playback

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

class BedtimeWindowTest :
    FunSpec({
        val overnight = BedtimeWindow(startMinute = 22 * 60, endMinute = 7 * 60)
        val evening = BedtimeWindow(startMinute = 20 * 60, endMinute = 23 * 60)
        val london = TimeZone.of("Europe/London")

        fun at(text: String) = LocalDateTime.parse(text).toInstant(london)

        test("an overnight window holds late evening and early morning, not the day") {
            overnight.contains(LocalTime(22, 0)) shouldBe true
            overnight.contains(LocalTime(23, 59)) shouldBe true
            overnight.contains(LocalTime(0, 0)) shouldBe true
            overnight.contains(LocalTime(6, 59)) shouldBe true
            overnight.contains(LocalTime(7, 0)) shouldBe false
            overnight.contains(LocalTime(21, 59)) shouldBe false
            overnight.contains(LocalTime(12, 0)) shouldBe false
        }

        test("a same-day window is start-inclusive and end-exclusive") {
            evening.contains(LocalTime(20, 0)) shouldBe true
            evening.contains(LocalTime(22, 59)) shouldBe true
            evening.contains(LocalTime(23, 0)) shouldBe false
            evening.contains(LocalTime(19, 59)) shouldBe false
        }

        test("the next start is today when it is still ahead, else tomorrow") {
            overnight.nextStartAfter(at("2026-12-14T21:00"), london) shouldBe at("2026-12-14T22:00")
            overnight.nextStartAfter(at("2026-12-14T22:00"), london) shouldBe at("2026-12-15T22:00")
        }

        test("the end of tonight's window is tomorrow morning when bedtime crosses midnight") {
            overnight.nextEndAfter(at("2026-12-14T23:30"), london) shouldBe at("2026-12-15T07:00")
            overnight.nextEndAfter(at("2026-12-15T02:00"), london) shouldBe at("2026-12-15T07:00")
        }

        test("a start inside the spring-forward gap shifts forward by the length of the gap") {
            val gap = BedtimeWindow(startMinute = 1 * 60 + 30, endMinute = 6 * 60)
            // 29 March 2026: Europe/London jumps 01:00 → 02:00, so 01:30 does not exist and lands on 02:30.
            gap.nextStartAfter(at("2026-03-29T00:00"), london) shouldBe at("2026-03-29T02:30")
        }

        test("a window cannot start and end at the same minute, or leave the day") {
            shouldThrow<IllegalArgumentException> { BedtimeWindow(600, 600) }
            shouldThrow<IllegalArgumentException> { BedtimeWindow(-1, 600) }
            shouldThrow<IllegalArgumentException> { BedtimeWindow(0, 1440) }
            BedtimeWindow.orNull(600, 600) shouldBe null
        }
    })
