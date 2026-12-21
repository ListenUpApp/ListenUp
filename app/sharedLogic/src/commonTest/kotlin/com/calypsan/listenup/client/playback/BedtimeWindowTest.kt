package com.calypsan.listenup.client.playback

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlin.time.Instant

class BedtimeWindowTest :
    FunSpec({
        val overnight = BedtimeWindow(startMinute = 22 * 60, endMinute = 7 * 60)
        val evening = BedtimeWindow(startMinute = 20 * 60, endMinute = 23 * 60)
        val london = TimeZoneContext.System.get("Europe/London")

        fun at(text: String) = LocalDateTime.parse(text).toInstant(london, TransitionHandler.USE_OFFSET_BEFORE)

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

        test("on a fall-back night, an end inside the repeated hour is its second, later occurrence") {
            // 1 November 2026: America/Chicago goes back 02:00 CDT → 01:00 CST, so 01:30 happens twice. Local time
            // is back inside the window after the change, so the window ends at the second 01:30.
            val chicago = TimeZoneContext.System.get("America/Chicago")
            val lateNight = BedtimeWindow(startMinute = 22 * 60, endMinute = 1 * 60 + 30)
            val evening = Instant.parse("2026-11-01T03:30:00Z") // 22:30 CDT, 31 October
            lateNight.nextEndAfter(evening, chicago) shouldBe Instant.parse("2026-11-01T07:30:00Z") // 01:30 CST
        }

        test("the start of the window now in progress, or null outside it") {
            overnight.startOfCurrent(at("2026-12-14T23:30"), london) shouldBe at("2026-12-14T22:00")
            overnight.startOfCurrent(at("2026-12-15T02:00"), london) shouldBe at("2026-12-14T22:00")
            overnight.startOfCurrent(at("2026-12-14T22:00"), london) shouldBe at("2026-12-14T22:00")
            overnight.startOfCurrent(at("2026-12-15T07:00"), london) shouldBe null
        }

        test("on a fall-back night, the repeated hour belongs to the same window as before the change") {
            val chicago = TimeZoneContext.System.get("America/Chicago")
            val lateNight = BedtimeWindow(startMinute = 22 * 60, endMinute = 1 * 60 + 30)
            val tonight = Instant.parse("2026-11-01T03:00:00Z") // 22:00 CDT, 31 October
            lateNight.startOfCurrent(Instant.parse("2026-11-01T06:15:00Z"), chicago) shouldBe tonight // 01:15 CDT
            lateNight.startOfCurrent(Instant.parse("2026-11-01T06:45:00Z"), chicago) shouldBe null // 01:45 CDT
            lateNight.startOfCurrent(Instant.parse("2026-11-01T07:15:00Z"), chicago) shouldBe tonight // 01:15 CST
        }

        test("a window cannot start and end at the same minute, or leave the day") {
            shouldThrow<IllegalArgumentException> { BedtimeWindow(600, 600) }
            shouldThrow<IllegalArgumentException> { BedtimeWindow(-1, 600) }
            shouldThrow<IllegalArgumentException> { BedtimeWindow(0, 1440) }
            BedtimeWindow.orNull(600, 600) shouldBe null
        }
    })
