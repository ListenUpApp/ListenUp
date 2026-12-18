package com.calypsan.listenup.client.features.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.calypsan.listenup.client.presentation.settings.HardcoverRowState
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.client.testing.Windows
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings › Account's "Let assistants use ListenUp" switch, as the approved design lays it out. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = Windows.PHONE)
class AssistantAccessRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the switch sits in Account right after Hardcover, with its description`() {
        setContent(assistantAccessEnabled = false)

        composeRule.onNodeWithText(DESCRIPTION).performScrollTo().assertIsDisplayed()
        val hardcover = composeRule.onNodeWithText("Hardcover").getUnclippedBoundsInRoot()
        val assistants = composeRule.onNodeWithText(TITLE).getUnclippedBoundsInRoot()
        val haptics = composeRule.onNodeWithText("Haptic feedback").getUnclippedBoundsInRoot()
        assistants.top shouldBeGreaterThan hardcover.top
        haptics.top shouldBeGreaterThan assistants.top
    }

    @Test
    fun `tapping the row turns it on at once, and the description stays the same`() {
        var enabled by mutableStateOf(false)
        val changes = mutableListOf<Boolean>()
        setContent(
            assistantAccessEnabled = { enabled },
            onChange = { turnedOn ->
                changes += turnedOn
                enabled = turnedOn
            },
        )

        composeRule
            .onNodeWithText(TITLE)
            .performScrollTo()
            .assertIsOff()
            .performClick()

        changes shouldBe [true]
        composeRule.onNodeWithText(TITLE).assertIsOn()
        composeRule.onNodeWithText(DESCRIPTION).assertIsDisplayed()
    }

    @Test
    fun `where the device can't host assistant functions there is no switch`() {
        setContent(assistantAccessEnabled = null)

        composeRule.onNodeWithText("Haptic feedback").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(TITLE).assertDoesNotExist()
    }

    private fun setContent(
        assistantAccessEnabled: Boolean?,
        onChange: (Boolean) -> Unit = {},
    ) = setContent({ assistantAccessEnabled }, onChange)

    private fun setContent(
        assistantAccessEnabled: () -> Boolean?,
        onChange: (Boolean) -> Unit,
    ) {
        composeRule.setContent {
            MaterialTheme {
                SettingsContent(
                    state = SettingsUiState(isLoading = false, appVersion = "1.0"),
                    actions = NoOpActions,
                    showDynamicColors = false,
                    showSleepTimer = true,
                    onNavigateToDevices = {},
                    onNavigateToStorage = {},
                    onNavigateToLicenses = {},
                    onNavigateToNotificationSettings = {},
                    onSignOutClick = {},
                    onShareLogs = {},
                    onSendTestNotification = {},
                    hardcoverRow = HardcoverRowState.NotConnected,
                    assistantAccessEnabled = assistantAccessEnabled(),
                    onAssistantAccessChange = onChange,
                )
            }
        }
    }

    private companion object {
        const val TITLE = "Let assistants use ListenUp"
        const val DESCRIPTION =
            "Assistants like Gemini can play your books and see your library and progress. " +
                "Their provider may process what they see."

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
