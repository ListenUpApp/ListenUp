package com.calypsan.listenup.client.design.components

import com.calypsan.listenup.client.testing.setOptionContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An option the connected server can't do yet: what its row says, what a tap does, and how it comes alive. */
@Config(qualifiers = "w390dp-h844dp")
@RunWith(RobolectricTestRunner::class)
class UnavailableOptionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val tooOld = FeatureAvailability.NeedsNewerServer("0.9.21", serverVersion = "0.9.1", isAdmin = false)
    private var availability by mutableStateOf<FeatureAvailability>(tooOld)
    private val changes = mutableListOf<Boolean>()

    private fun showSwitch() =
        composeRule.setOptionContent {
            MaterialTheme {
                SettingToggleRow(
                    title = "Bedtime",
                    subtitle = "What it does",
                    icon = ListenUpIcons.BedtimeFilled,
                    checked = false,
                    onCheckedChange = { changes += it },
                    availability = availability,
                )
            }
        }

    private fun row() = composeRule.onNodeWithText("Bedtime")

    @Test
    fun `the row is one button that says its name, its state and the reason, and that a tap tells more`() {
        showSwitch()

        row()
            .assertTextEquals("Bedtime", "Needs ListenUp server 0.9.21 or newer")
            .assertIsEnabled()
            .assertTouchTargetAtLeast()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assert(
                SemanticsMatcher("a tap is announced as learn more") { node ->
                    node.config[SemanticsActions.OnClick].label == "learn more"
                },
            )
    }

    @Test
    fun `a tap explains and never changes the setting`() {
        showSwitch()

        row().performClick()

        composeRule.onNodeWithText("Bedtime needs a newer server").assertExists()
        composeRule.onNodeWithText("This server runs ListenUp 0.9.1. Bedtime needs 0.9.21 or newer.").assertExists()
        composeRule.onNodeWithText("Ask the person who runs your server to update it.").assertExists()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithText("Bedtime needs a newer server").assertDoesNotExist()
        changes shouldBe emptyList()
    }

    @Test
    fun `a tap also asks the server again`() {
        var asked = 0
        composeRule.setOptionContent {
            CompositionLocalProvider(LocalAskServerAgain provides { asked++ }) {
                MaterialTheme { SettingRow(title = "Time zone", availability = tooOld) }
            }
        }
        asked shouldBe 0

        composeRule.onNodeWithText("Time zone").performClick()

        asked shouldBe 1
    }

    @Test
    fun `part and book titles are spoken of in the plural, whatever is known of the server`() {
        availability = tooOld.copy(neededVersion = "0.9.2", isAdmin = true)
        composeRule.setOptionContent {
            MaterialTheme {
                ServerSupportDialog(ExplainedName.PartAndBookTitles, availability, onDismiss = {})
            }
        }

        composeRule.onNodeWithText("Part and book titles need a newer server").assertExists()
        composeRule
            .onNodeWithText("This server runs ListenUp 0.9.1. Part and book titles need 0.9.2 or newer.")
            .assertExists()
        composeRule.onNodeWithText("Update ListenUp on the server to use them.").assertExists()

        availability = tooOld.copy(neededVersion = null)
        composeRule
            .onNodeWithText("This server runs ListenUp 0.9.1. Part and book titles need a newer version.")
            .assertExists()
        composeRule.onNodeWithText("Ask the person who runs your server to update it.").assertExists()

        availability = FeatureAvailability.ServerUnknown
        composeRule.onNodeWithText("whether part and book titles work there", substring = true).assertExists()
    }

    @Test
    fun `an admin is told what to do`() {
        availability = tooOld.copy(isAdmin = true)
        showSwitch()

        row().performClick()

        composeRule.onNodeWithText("Update ListenUp on the server to use Bedtime.").assertExists()
    }

    @Test
    fun `a server that was never reached is not called too old`() {
        availability = FeatureAvailability.ServerUnknown
        showSwitch()
        composeRule.onNodeWithText("Connect to your server to change this").assertExists()

        row().performClick()

        composeRule.onNodeWithText("Connect to your server").assertExists()
        composeRule
            .onNodeWithText(
                "ListenUp hasn’t reached your server yet, so it can’t tell whether Bedtime works there. " +
                    "Connect to it and try again.",
            ).assertExists()
    }

    @Test
    fun `without a known version the reason and the explanation name none`() {
        availability = tooOld.copy(neededVersion = null)
        showSwitch()
        composeRule.onNodeWithText("Needs a newer ListenUp server").assertExists()

        row().performClick()

        composeRule.onNodeWithText("This server runs ListenUp 0.9.1. Bedtime needs a newer version.").assertExists()
    }

    @Test
    fun `when the server is updated the explanation closes and the same row is a switch again`() {
        showSwitch()
        val before = row().fetchSemanticsNode().id
        row().performClick()

        availability = FeatureAvailability.Available
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Bedtime needs a newer server").assertDoesNotExist()
        row().assertIsOff().assertTextEquals("Bedtime", "What it does")
        row().fetchSemanticsNode().id shouldBe before
        row().performClick()
        changes shouldBe [true]
    }

    @Test
    fun `a row that opens a page explains instead, and keeps showing its value`() {
        var opened = false
        composeRule.setOptionContent {
            MaterialTheme {
                SettingRow(
                    title = "Time zone",
                    subtitle = "Automatic · London",
                    isSubtitleValue = true,
                    onClick = { opened = true },
                    availability = tooOld,
                )
            }
        }

        composeRule
            .onNodeWithText("Time zone")
            .assertTextEquals("Time zone", "Automatic · London", "Needs ListenUp server 0.9.21 or newer")
            .performClick()

        composeRule.onNodeWithText("Time zone needs a newer server").assertExists()
        opened shouldBe false
    }

    @Test
    fun `a grayed button and its reason are one button that explains`() {
        composeRule.setOptionContent {
            MaterialTheme { AdjustPhotoButton(onClick = {}, availability = tooOld, enabled = true) }
        }

        composeRule
            .onNodeWithText("Adjust photo")
            .assertTextEquals("Adjust photo", "Needs ListenUp server 0.9.21 or newer")
            .assertTouchTargetAtLeast()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        composeRule.onNodeWithText("Adjust photo needs a newer server").assertExists()
    }
}
