package com.calypsan.listenup.domain.stats

import com.calypsan.listenup.api.dto.auth.TIMEZONE_MAX
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class StatsTimeZoneTest :
    FunSpec({
        test("a real IANA id is valid") {
            StatsTimeZone.Manual("Asia/Tokyo").isValid() shouldBe true
        }
        test("an unknown id is not valid") {
            StatsTimeZone.Manual("Narnia/Cair_Paravel").isValid() shouldBe false
        }
        test("SYSTEM is not a zone a listener can pin, though some tz databases resolve it to the host's zone") {
            StatsTimeZone.Manual("SYSTEM").isValid() shouldBe false
        }
        test("a fixed offset is not a named zone") {
            StatsTimeZone.Manual("+05:30").isValid() shouldBe false
            StatsTimeZone.Manual("GMT+5").isValid() shouldBe false
            StatsTimeZone.Manual("UTC+09:00").isValid() shouldBe false
            StatsTimeZone.Manual("Z").isValid() shouldBe false
        }
        test("an id over the boundary length is not valid") {
            StatsTimeZone.Manual("A".repeat(TIMEZONE_MAX + 1)).isValid() shouldBe false
        }
        test("Automatic is always valid") {
            StatsTimeZone.Automatic.isValid() shouldBe true
        }
        test("storage round-trips both arms, null meaning Automatic") {
            StatsTimeZone.Automatic.storedId shouldBe null
            StatsTimeZone.Manual("Europe/London").storedId shouldBe "Europe/London"
            StatsTimeZone.fromStoredId(null) shouldBe StatsTimeZone.Automatic
            StatsTimeZone.fromStoredId("Europe/London") shouldBe StatsTimeZone.Manual("Europe/London")
        }
    })
