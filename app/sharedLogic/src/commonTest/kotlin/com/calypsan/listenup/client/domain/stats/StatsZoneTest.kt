package com.calypsan.listenup.client.domain.stats

import app.cash.turbine.test
import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.domain.stats.StatsTimeZone
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext

class StatsZoneTest :
    FunSpec({
        val base = UserPreferences(1f, 0f, 30, 10, null)
        val london = TimeZoneContext.System.get("Europe/London")
        val tokyo = TimeZoneContext.System.get("Asia/Tokyo")

        test("Automatic follows the device; Manual pins its zone; an unknown stored id falls back to the device") {
            val prefs = MutableStateFlow(base)
            statsZone(prefs, system = { london }).test {
                awaitItem()() shouldBe london
                prefs.value = base.copy(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo"))
                awaitItem()() shouldBe tokyo
                prefs.value = base.copy(statsTimeZone = StatsTimeZone.Manual("Gone/Zone"))
                awaitItem()() shouldBe london
            }
        }

        test("Automatic re-reads the device's zone at every call, so travel shows without a preference change") {
            var device = london
            statsZone(MutableStateFlow(base), system = { device }).test {
                val resolve = awaitItem()
                resolve() shouldBe london
                device = tokyo
                resolve() shouldBe tokyo
                expectNoEvents()
            }
        }

        test("Manual stays pinned however the device's zone moves") {
            var device = london
            statsZone(
                MutableStateFlow(base.copy(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo"))),
                system = { device },
            ).test {
                val resolve = awaitItem()
                device = TimeZone.UTC
                resolve() shouldBe tokyo
            }
        }

        test("an unrelated preference change doesn't re-emit") {
            val prefs = MutableStateFlow(base)
            statsZone(prefs, system = { london }).test {
                awaitItem()
                prefs.value = base.copy(defaultPlaybackSpeed = 1.5f)
                expectNoEvents()
            }
        }
    })
