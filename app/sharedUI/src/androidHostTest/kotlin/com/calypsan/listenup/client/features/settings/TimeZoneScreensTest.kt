package com.calypsan.listenup.client.features.settings

import com.calypsan.listenup.client.testing.setOptionContent
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import androidx.compose.ui.test.onFirst
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.domain.stats.StatsTimeZone
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings → Listening stats → Time zone: the row that names the zone, the screen with its Set
 * automatically switch, and the searchable zone list.
 */
@Config(qualifiers = "en-rUS-w412dp-h915dp")
@RunWith(RobolectricTestRunner::class)
class TimeZoneScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val automaticChanges = mutableListOf<Boolean>()
    private var pickerOpened = 0
    private val picks = mutableListOf<String>()

    private fun state(zone: StatsTimeZone) =
        SettingsUiState(isLoading = false, appVersion = "1.0", statsTimeZone = zone, deviceZone = LONDON)

    private fun settings(zone: StatsTimeZone) {
        composeRule.setOptionContent {
            MaterialTheme {
                TimeZoneSettings(
                    state = state(zone),
                    onAutomaticChange = { automaticChanges += it },
                    onOpenPicker = { pickerOpened++ },
                )
            }
        }
    }

    private fun picker(currentId: String) {
        composeRule.setOptionContent {
            MaterialTheme {
                TimeZonePicker(
                    currentId = currentId,
                    deviceZone = LONDON,
                    entries = [LONDON, NEW_YORK, TOKYO],
                    onPick = { picks += it },
                    onBack = {},
                )
            }
        }
    }

    private val toggleable = SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState)

    @Test
    fun `a pick made once the server can't keep a zone explains, and leaves the list open`() {
        var state by mutableStateOf(state(StatsTimeZone.Automatic))
        val zones = mutableListOf<StatsTimeZone>()
        composeRule.setOptionContent {
            MaterialTheme { TimeZonePickerPage(state = state, onPick = { zones += it }, onBack = {}) }
        }
        composeRule.onAllNodesWithText("London", substring = true).onFirst().performClick()
        zones shouldBe [StatsTimeZone.Manual("Europe/London")]

        state =
            state.copy(
                statsTimeZoneAvailability =
                    FeatureAvailability.NeedsNewerServer("0.9.21", serverVersion = "0.9.1", isAdmin = false),
            )
        composeRule.onAllNodesWithText("London", substring = true).onFirst().performClick()

        composeRule.onNodeWithText("Time zone needs a newer server").assertExists()
        zones.size shouldBe 1
    }

    @Test
    fun `the Listening stats row names Automatic and the device's city`() {
        composeRule.setOptionContent {
            MaterialTheme { ListeningStatsSection(state = state(StatsTimeZone.Automatic), onOpenTimeZone = {}) }
        }
        composeRule.onNodeWithText("Listening stats").assertExists()
        composeRule.onNodeWithText("Automatic · London").assertExists()
        composeRule.onNodeWithText("Where your day starts for streaks and listening stats.").assertExists()
    }

    @Test
    fun `the Listening stats row names Manual and the chosen city, and opens the Time zone screen`() {
        var opened = 0
        composeRule.setOptionContent {
            MaterialTheme {
                ListeningStatsSection(state = state(StatsTimeZone.Manual("Asia/Tokyo")), onOpenTimeZone = { opened++ })
            }
        }
        composeRule.onNodeWithText("Manual · Tokyo").performClick()
        opened shouldBe 1
    }

    @Test
    fun `automatic - the switch is on and the device's zone is shown but can't be changed`() {
        settings(StatsTimeZone.Automatic)
        composeRule.onNode(hasText("Set time zone automatically") and toggleable).assertIsOn()
        composeRule.onNodeWithText("Use this device’s time zone").assertExists()
        composeRule.onNodeWithText("London · GMT+0").assertIsNotEnabled()
        composeRule.onNodeWithText(FOOTER).assertExists()
    }

    @Test
    fun `toggling the switch reports it`() {
        settings(StatsTimeZone.Automatic)
        composeRule.onNodeWithText("Set time zone automatically").performClick()
        automaticChanges shouldBe [false]
    }

    @Test
    fun `manual on the device's zone - the zone opens the list, and there is no away line`() {
        settings(StatsTimeZone.Manual("Europe/London"))
        composeRule.onNode(hasText("Set time zone automatically") and toggleable).assertIsOff()
        composeRule.onNodeWithText("London · GMT+0").assertIsEnabled().performClick()
        pickerOpened shouldBe 1
        composeRule.onNodeWithText("This device is in", substring = true).assertDoesNotExist()
    }

    @Test
    fun `manual elsewhere - the chosen zone, and a line saying where this device is`() {
        settings(StatsTimeZone.Manual("Asia/Tokyo"))
        composeRule.onNodeWithText("Tokyo · GMT+9").assertIsEnabled()
        composeRule
            .onNodeWithText(
                "This device is in London (GMT+0). Your listening days start at midnight in Tokyo (GMT+9).",
            ).assertExists()
    }

    @Test
    fun `manual on a zone this device doesn't know - named by its id's city, never as the device's`() {
        settings(StatsTimeZone.Manual("Mars/Olympus_Mons"))
        composeRule.onNodeWithText("Olympus Mons").assertIsEnabled()
        composeRule.onNodeWithText("London", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the list - Current location holds the device's zone, checked when it is the choice, then all zones`() {
        picker(currentId = "Europe/London")
        composeRule.onNodeWithText("Current location").assertExists()
        composeRule.onNodeWithText("All time zones").assertExists()
        composeRule.onAllNodesWithText("London").assertCountEquals(2)
        composeRule
            .onAllNodesWithText("London")[0]
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        composeRule
            .onNodeWithText("Tokyo")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
        composeRule.onNodeWithText("Asia · GMT+9").assertExists()
    }

    @Test
    fun `searching leaves the matches under a count, without Current location`() {
        picker(currentId = "Europe/London")
        composeRule.onNode(hasSetTextAction()).performTextInput("tok")
        composeRule.onNodeWithText("1 match").assertExists()
        composeRule.onNodeWithText("Tokyo").assertExists()
        composeRule.onNodeWithText("London").assertDoesNotExist()
        composeRule.onNodeWithText("Current location").assertDoesNotExist()
    }

    @Test
    fun `two matches are counted in the plural`() {
        picker(currentId = "Europe/London")
        composeRule.onNode(hasSetTextAction()).performTextInput("o")
        composeRule.onNodeWithText("3 matches").assertExists()
    }

    @Test
    fun `a search that matches nothing says so`() {
        picker(currentId = "Europe/London")
        composeRule.onNode(hasSetTextAction()).performTextInput("Narnia")
        composeRule.onNodeWithText("No time zones match “Narnia”").assertExists()
        composeRule.onNodeWithText("All time zones").assertDoesNotExist()
    }

    @Test
    fun `picking a zone reports its id`() {
        picker(currentId = "Europe/London")
        composeRule.onNodeWithText("Tokyo").performClick()
        picks shouldBe ["Asia/Tokyo"]
    }

    private companion object {
        val LONDON = TimeZoneEntry(id = "Europe/London", city = "London", region = "Europe", offsetLabel = "GMT+0")
        val NEW_YORK =
            TimeZoneEntry(id = "America/New_York", city = "New York", region = "America", offsetLabel = "GMT−5")
        val TOKYO = TimeZoneEntry(id = "Asia/Tokyo", city = "Tokyo", region = "Asia", offsetLabel = "GMT+9")

        const val FOOTER =
            "Sets where your day starts for streaks and listening stats. Clock times and bedtime follow this " +
                "device. Syncs to your other devices."
    }
}
