package com.calypsan.listenup.client.domain.stats

import app.cash.turbine.test
import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.domain.stats.StatsTimeZone
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone

class StatsZoneTest :
    FunSpec({
        val base = UserPreferences(1f, 0f, 30, 10, null)
        val device = TimeZone.of("Europe/London")

        test("Automatic follows the device; Manual pins its zone; an unknown stored id falls back to the device") {
            val prefs = MutableStateFlow(base)
            statsZone(prefs, system = { device }).test {
                awaitItem() shouldBe device
                prefs.value = base.copy(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo"))
                awaitItem() shouldBe TimeZone.of("Asia/Tokyo")
                prefs.value = base.copy(statsTimeZone = StatsTimeZone.Manual("Gone/Zone"))
                awaitItem() shouldBe device
            }
        }

        test("an unrelated preference change doesn't re-emit") {
            val prefs = MutableStateFlow(base)
            statsZone(prefs, system = { device }).test {
                awaitItem()
                prefs.value = base.copy(defaultPlaybackSpeed = 1.5f)
                expectNoEvents()
            }
        }
    })
