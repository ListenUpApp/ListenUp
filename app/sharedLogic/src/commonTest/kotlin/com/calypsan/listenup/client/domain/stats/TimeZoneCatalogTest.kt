package com.calypsan.listenup.client.domain.stats

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Instant

class TimeZoneCatalogTest :
    FunSpec({
        val december = Instant.parse("2026-12-16T12:00:00Z")
        val entries =
            TimeZoneCatalog.entries(
                ids =
                    setOf(
                        "Asia/Tokyo",
                        "America/New_York",
                        "Asia/Kolkata",
                        "America/St_Johns",
                        "UTC",
                        "Etc/GMT+5",
                        "Europe/London",
                    ),
                now = december,
            )

        test("city and region come from the id; underscores become spaces") {
            val newYork = entries.single { it.id == "America/New_York" }
            newYork.city shouldBe "New York"
            newYork.region shouldBe "America"
        }

        test("a three-segment id keeps the first segment as region and the last as city") {
            val buenosAires = TimeZoneCatalog.entry("America/Argentina/Buenos_Aires", december).shouldNotBeNull()
            buenosAires.city shouldBe "Buenos Aires"
            buenosAires.region shouldBe "America"
        }

        test("offsets read GMT+9, GMT+5:30, GMT−3:30 (true minus), GMT+0") {
            entries.single { it.id == "Asia/Tokyo" }.offsetLabel shouldBe "GMT+9"
            entries.single { it.id == "Asia/Kolkata" }.offsetLabel shouldBe "GMT+5:30"
            entries.single { it.id == "America/St_Johns" }.offsetLabel shouldBe "GMT−3:30"
            entries.single { it.id == "Europe/London" }.offsetLabel shouldBe "GMT+0"
        }

        test("only Region/City ids are listed, alphabetical by city") {
            entries.map { it.id } shouldContainExactly
                ["Asia/Kolkata", "Europe/London", "America/New_York", "America/St_Johns", "Asia/Tokyo"]
        }

        test("search matches city, region or offset, case-insensitively") {
            TimeZoneCatalog.search(entries, "tok").map { it.id } shouldBe ["Asia/Tokyo"]
            TimeZoneCatalog.search(entries, "america").map { it.id } shouldBe
                ["America/New_York", "America/St_Johns"]
            TimeZoneCatalog.search(entries, "gmt+9").map { it.id } shouldBe ["Asia/Tokyo"]
            TimeZoneCatalog.search(entries, "  ") shouldBe entries
            TimeZoneCatalog.search(entries, "Narnia") shouldBe []
        }

        test("search accepts a typed hyphen for the minus sign the labels show") {
            TimeZoneCatalog.search(entries, "gmt-3:30").map { it.id } shouldBe ["America/St_Johns"]
        }

        test("entry(id) labels a single zone, for the 'Current location' and row values") {
            TimeZoneCatalog.entry("Asia/Tokyo", december)?.offsetLabel shouldBe "GMT+9"
            TimeZoneCatalog.entry("Gone/Zone", december) shouldBe null
        }

        test("the platform catalog lists real zones and no bare or Etc ids") {
            val all = TimeZoneCatalog.entries()
            all.any { it.id == "Europe/London" } shouldBe true
            all.none { it.id == "UTC" || it.id.startsWith("Etc/") } shouldBe true
        }
    })
