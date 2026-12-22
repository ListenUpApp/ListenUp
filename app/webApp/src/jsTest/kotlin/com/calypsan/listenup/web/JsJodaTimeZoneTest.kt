package com.calypsan.listenup.web

import com.calypsan.listenup.client.domain.stats.TimeZoneCatalog
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.datetime.TimeZoneContext
import kotlin.time.Instant

/**
 * A manual stats time zone is resolved by name, and the picker lists every zone, so the browser needs the IANA
 * database that js-joda leaves out by default.
 */
class JsJodaTimeZoneTest :
    FunSpec({
        beforeSpec { loadTimeZoneDatabase() }

        test("named zones resolve in the browser") {
            TimeZoneContext.System
                .get("Asia/Tokyo")
                .offsetAt(Instant.parse("2026-12-16T00:00:00Z"))
                .totalSeconds shouldBe 9 * 3600
        }

        test("the picker lists every region/city zone") {
            TimeZoneCatalog.entries().size shouldBeGreaterThan 300
        }
    })
