package com.calypsan.listenup.client.features.settings

import com.calypsan.listenup.client.testing.setOptionContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings → Sleep timer on a server from before Bedtime: what is grayed, what still works, and what a tap says. */
@Config(qualifiers = "en-rUS-w412dp-h915dp")
@RunWith(RobolectricTestRunner::class)
class SettingsOnOldServerTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val tooOld = FeatureAvailability.NeedsNewerServer("0.9.21", serverVersion = "0.9.1", isAdmin = true)
    private val timers = mutableListOf<Int?>()
    private var bedtimeChanges = 0

    private fun section(
        availability: FeatureAvailability,
        bedtime: BedtimeSettings = BedtimeSettings.DEFAULT,
    ) = composeRule.setOptionContent {
        MaterialTheme {
            SleepTimerSection(
                state =
                    SettingsUiState(
                        isLoading = false,
                        appVersion = "0.9.21",
                        defaultSleepTimerMin = 30,
                        bedtime = bedtime,
                        bedtimeAvailability = availability,
                        sleepTimerOffAvailability = availability,
                    ),
                actions =
                    NoOpActions.copy(
                        onSleepTimerChange = { timers += it },
                        onBedtimeEnabledChange = { bedtimeChanges++ },
                        onBedtimeWindowChange = { _, _ -> bedtimeChanges++ },
                        onBedtimeLengthChange = { bedtimeChanges++ },
                    ),
            )
        }
    }

    private fun inMenu(text: String) = composeRule.onNode(hasText(text) and hasAnyAncestor(isPopup()))

    @Test
    fun `the default timer still changes, and only Off is grayed with the reason under it`() {
        section(tooOld)
        composeRule.onNodeWithText("Where the sleep timer starts", substring = true).assertExists()

        composeRule.onNodeWithText("30 min").performClick()
        inMenu("Off").assertIsNotEnabled()
        inMenu("Needs ListenUp server 0.9.21 or newer").assertIsEnabled()
        inMenu("45 min").performClick()

        timers shouldBe [45]
    }

    @Test
    fun `the reason in the menu closes it and explains`() {
        section(tooOld)
        composeRule.onNodeWithText("30 min").performClick()

        inMenu("Needs ListenUp server 0.9.21 or newer").performClick()

        composeRule.onNodeWithText("“Off” needs a newer server").assertExists()
        composeRule.onNodeWithText("45 min").assertDoesNotExist()
        timers shouldBe emptyList()
    }

    @Test
    fun `before any server has answered the whole default timer waits`() {
        section(FeatureAvailability.ServerUnknown)

        composeRule.onNodeWithText("Default timer").performClick()

        composeRule.onNodeWithText("Connect to your server").assertExists()
        composeRule.onNodeWithText("45 min").assertDoesNotExist()
    }

    @Test
    fun `hours already shown explain Bedtime, and change nothing`() {
        section(tooOld, bedtime = BedtimeSettings.DEFAULT.copy(enabled = true))

        for (row in ["Starts", "Ends", "Sleep after"]) {
            composeRule.onNodeWithText(row).performClick()
            composeRule.onNodeWithText("Bedtime needs a newer server").assertExists()
            composeRule.onNodeWithText("OK").performClick()
        }

        bedtimeChanges shouldBe 0
    }
}
