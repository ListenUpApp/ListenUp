package com.calypsan.listenup.server.api

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant

class HardcoverReadPairingTest :
    FunSpec({
        fun noon(date: String): Long =
            LocalDateTime.parse("${date}T12:00").toInstant(TimeZone.UTC, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds()

        test("the closest pair is taken first, whatever order the finishes arrive in") {
            val early = noon("2026-10-01")
            val late = noon("2026-10-04")
            val read = noon("2026-10-03")

            pairWithHardcover(own = [early, late], hardcover = [read], zone = TimeZone.UTC) shouldBe
                PairedReads(alsoOnHardcover = [late], hardcoverOnly = [])
        }

        test("two reads equally near one finish: the earlier pairs, the later stays a Hardcover read") {
            val listened = noon("2026-10-02")
            val before = noon("2026-10-01")
            val after = noon("2026-10-03")

            pairWithHardcover(own = [listened], hardcover = [after, before], zone = TimeZone.UTC) shouldBe
                PairedReads(alsoOnHardcover = [listened], hardcoverOnly = [after])
        }

        test("each finish and each read pairs once at most") {
            val listened = noon("2026-10-02")
            val read = noon("2026-10-02")

            pairWithHardcover(own = [listened, listened], hardcover = [read], zone = TimeZone.UTC) shouldBe
                PairedReads(alsoOnHardcover = [listened], hardcoverOnly = [])
        }
    })
