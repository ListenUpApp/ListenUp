package com.calypsan.listenup.client.features.settings

import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeWindow
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings → Sleep timer → Bedtime: the switch, its hours, how long it sleeps after, and a window that can't close. */
@Config(qualifiers = "en-rUS-w412dp-h915dp")
@RunWith(RobolectricTestRunner::class)
class BedtimeSettingsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val enabledChanges = mutableListOf<Boolean>()
    private val windowChanges = mutableListOf<Pair<Int, Int>>()
    private val lengthChanges = mutableListOf<SleepTimerMode>()

    private fun section(
        bedtime: BedtimeSettings,
        clock: String = "12",
    ) {
        Settings.System.putString(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.System.TIME_12_24,
            clock,
        )
        composeRule.setContent {
            MaterialTheme {
                SleepTimerSection(
                    state = SettingsUiState(isLoading = false, appVersion = "1.0", bedtime = bedtime),
                    actions =
                        NoOpActions.copy(
                            onBedtimeEnabledChange = { enabledChanges += it },
                            onBedtimeWindowChange = { start, end -> windowChanges += start to end },
                            onBedtimeLengthChange = { lengthChanges += it },
                        ),
                )
            }
        }
    }

    private fun hasTextMatching(pattern: Regex) =
        SemanticsMatcher("text matches $pattern") { node ->
            node.config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .any { pattern.matches(it.text) }
        }

    @Test
    fun `off - the Bedtime switch and its hint, and no hours`() {
        section(BedtimeSettings.DEFAULT)
        composeRule
            .onNode(hasText("Bedtime") and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        composeRule
            .onNodeWithText("Turn on to start a sleep timer automatically during the hours you choose.")
            .assertExists()
        composeRule.onNodeWithText("Starts").assertDoesNotExist()
        composeRule.onNodeWithText("Sleep after").assertDoesNotExist()
    }

    @Test
    fun `on - the hours in the phone's 12-hour clock, the next morning said, and the length`() {
        section(ON)
        composeRule.onNodeWithText("Starts a sleep timer when you press play").assertExists()
        composeRule.onNodeWithText("Starts").assertExists()
        composeRule.onNode(hasTextMatching(Regex("""10:00\s?PM"""))).assertExists()
        composeRule.onNode(hasTextMatching(Regex("""7:00\s?AM · next day"""))).assertExists()
        composeRule.onNodeWithText("Sleep after").assertExists()
        composeRule.onNodeWithText("30 min").assertExists()
    }

    @Test
    fun `on a 24-hour phone the hours read 22 00 and 07 00`() {
        section(ON, clock = "24")
        composeRule.onNodeWithText("22:00").assertExists()
        composeRule.onNodeWithText("07:00 · next day").assertExists()
    }

    @Test
    fun `hours that end the same day say nothing about the next day`() {
        section(ON.copy(window = BedtimeWindow(startMinute = 13 * 60, endMinute = 15 * 60)), clock = "24")
        composeRule.onNodeWithText("15:00").assertExists()
        composeRule.onNode(hasTextMatching(Regex(""".*next day"""))).assertDoesNotExist()
    }

    @Test
    fun `on - the footer states the rule`() {
        section(ON)
        composeRule.onNodeWithText(FOOTER).assertExists()
    }

    @Test
    fun `off - no footer, since there are no hours for it to describe`() {
        section(BedtimeSettings.DEFAULT)
        composeRule.onNodeWithText(FOOTER).assertDoesNotExist()
    }

    @Test
    fun `toggling the switch reports it`() {
        section(ON)
        composeRule.onNodeWithText("Bedtime").performClick()
        enabledChanges shouldBe [false]
    }

    @Test
    fun `the Starts time opens a time picker at the start, and its OK saves the window`() {
        section(ON)
        composeRule.onNode(hasTextMatching(Regex("""10:00\s?PM"""))).performClick()
        composeRule.onNodeWithText("Select start time").assertExists()
        composeRule.onNodeWithContentDescription("Select hour", substring = true).assertTextEquals("10")
        pickMinutes(30)
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithText("Select start time").assertDoesNotExist()
        windowChanges shouldBe [22 * 60 + 30 to 7 * 60]
    }

    @Test
    fun `OK on an unchanged time saves nothing, and Cancel saves nothing`() {
        section(ON)
        composeRule.onNode(hasTextMatching(Regex("""10:00\s?PM"""))).performClick()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNode(hasTextMatching(Regex("""10:00\s?PM"""))).performClick()
        pickMinutes(30)
        composeRule.onNodeWithText("Cancel").performClick()
        windowChanges shouldBe emptyList()
    }

    /** Switches the open time picker to its minutes and taps [minutes] on the dial. */
    private fun pickMinutes(minutes: Int) {
        composeRule.onNodeWithContentDescription("Select minutes", substring = true).performClick()
        composeRule.onNodeWithContentDescription("$minutes minutes").performClick()
    }

    @Test
    fun `an end at the start is not saved, and the Ends row says why`() {
        section(ON.copy(window = BedtimeWindow(startMinute = 7 * 60 + 30, endMinute = 7 * 60)), clock = "24")
        composeRule.onNodeWithText("07:00 · next day").performClick()
        composeRule.onNodeWithText("Select end time").assertExists()
        pickMinutes(30)
        composeRule.onNodeWithText("OK").performClick()
        windowChanges shouldBe emptyList()
        composeRule.onNodeWithText("Can’t be the same as the start").assertExists()
    }

    @Test
    fun `Sleep after lists the durations and End of chapter, and a pick reports it`() {
        section(ON)
        composeRule.onNodeWithText("30 min").performClick()
        ["15 min", "45 min", "1 hour", "2 hours", "Custom"].forEach { composeRule.onNodeWithText(it).assertExists() }
        composeRule.onNodeWithText("End of chapter").performClick()
        lengthChanges shouldBe [SleepTimerMode.EndOfChapter]
    }

    @Test
    fun `Custom opens the stepper at the current length, in fives`() {
        section(ON)
        composeRule.onNodeWithText("30 min").performClick()
        composeRule.onNodeWithText("Custom").performClick()
        composeRule.onNodeWithContentDescription("5 minutes more").performClick()
        composeRule.onNodeWithText("35 min").assertExists()
        composeRule.onNodeWithText("OK").performClick()
        lengthChanges shouldBe [SleepTimerMode.Duration(35)]
    }

    @Test
    fun `a custom length is the checked value when the menu opens`() {
        section(ON.copy(length = SleepTimerMode.Duration(25)))
        composeRule.onNodeWithText("25 min").performClick()
        composeRule
            .onNode(hasText("25 min") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    private companion object {
        val ON = BedtimeSettings.DEFAULT.copy(enabled = true)

        const val FOOTER =
            "During these hours, pressing play starts a sleep timer. Cancel it to stay up; it comes back " +
                "tomorrow. Syncs to your other devices."

        val NoOpActions =
            SettingsActions(
                onThemeModeChange = {},
                onDynamicColorsChange = {},
                onPlaybackSpeedChange = {},
                onVolumeBoostChange = {},
                onSkipForwardChange = {},
                onSkipBackwardChange = {},
                onAutoRewindChange = {},
                onSleepTimerChange = {},
                onBedtimeEnabledChange = {},
                onBedtimeWindowChange = { _, _ -> },
                onBedtimeLengthChange = {},
                onIgnoreTitleArticlesChange = {},
                onHideSingleBookSeriesChange = {},
                onHapticFeedbackChange = {},
                onWifiOnlyDownloadsChange = {},
            )
    }
}
