package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.calypsan.listenup.client.features.auth.components.CODE_FIELD_TAG
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceUiState
import com.calypsan.listenup.client.presentation.auth.DeviceCodeProblem
import com.calypsan.listenup.client.presentation.auth.DeviceToApprove
import com.calypsan.listenup.client.testing.Windows
import com.calypsan.listenup.client.testing.assertSideBySide
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The question about signing another device in, and typing its code. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = Windows.PHONE)
class ApproveDeviceSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val done = mutableListOf<String>()
    private var state by mutableStateOf<ApproveDeviceUiState>(QUESTION)

    private fun show(first: ApproveDeviceUiState) {
        state = first
        composeRule.setContent {
            MaterialTheme {
                ApproveDeviceSheet(
                    state = state,
                    thisDevice = "phone",
                    actions =
                        ApproveDeviceActions(
                            enterCode = { done += "code $it" },
                            retry = { done += "retry" },
                            approve = { done += "approve" },
                            decline = { done += "decline" },
                            makePin = { done += "pin" },
                            close = { done += "close" },
                        ),
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun tap(text: String) = composeRule.onNodeWithText(text).performClick()

    @Test
    fun `the question names the device, the person, the server and the code, and takes either answer`() {
        show(QUESTION)

        composeRule.onNodeWithText("Sign in to Living Room TV as Simon?").assertIsDisplayed()
        composeRule.onNodeWithText("Android TV").assertIsDisplayed()
        composeRule.onNodeWithText("Home", substring = true).assertExists()
        composeRule.onNodeWithText("K7QF-2M9X", substring = true).assertExists()
        tap("Sign in")
        tap("Not me")

        done shouldContainExactly ["approve", "decline"]
    }

    @Test
    fun `a device without a name is asked about by its kind`() {
        show(QUESTION.copy(device = TV.copy(name = null)))

        composeRule.onNodeWithText("Sign in to this Android TV as Simon?").assertIsDisplayed()
        composeRule.onNodeWithText("It has no name of its own").assertExists()
    }

    @Test
    fun `both answers rest while one is on its way`() {
        show(QUESTION.copy(isAnswering = true))

        composeRule.onNodeWithText("Signing in…").assertIsNotEnabled()
        composeRule.onNodeWithText("Not me").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `in a dialog the answers stand side by side, the yes last`() {
        show(QUESTION)

        assertSideBySide(composeRule.onNodeWithText("Not me"), composeRule.onNodeWithText("Sign in"))
    }

    @Test
    fun `an answer that didn't get through says so and leaves the question`() {
        show(QUESTION.copy(problem = DeviceCodeProblem.NO_SERVER))

        composeRule.onNodeWithText("ListenUp can’t reach your server. Try again in a moment.").assertExists()
        composeRule.onNodeWithText("Sign in to Living Room TV as Simon?").assertExists()
    }

    @Test
    fun `the eighth letter sends the code`() {
        show(ApproveDeviceUiState.EnterCode())

        composeRule.onNodeWithTag(CODE_FIELD_TAG).performTextInput("k7qf-2m9")
        composeRule.waitForIdle()
        done shouldContainExactly []
        composeRule.onNodeWithTag(CODE_FIELD_TAG).performTextInput("x")
        composeRule.waitForIdle()

        done shouldContainExactly ["code K7QF2M9X"]
    }

    @Test
    fun `a wrong code stays to be corrected, and changing it takes the problem away`() {
        show(ApproveDeviceUiState.EnterCode())
        composeRule.onNodeWithTag(CODE_FIELD_TAG).performTextInput("K7QF2M9Y")
        state = ApproveDeviceUiState.EnterCode(isChecking = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Checking the code").assertExists()
        state = ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.NOT_VALID)
        composeRule.waitForIdle()

        composeRule.onNodeWithText(WRONG).assertExists()
        composeRule.onNodeWithText("Y", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(CODE_FIELD_TAG).performTextReplacement("K7QF2M9")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(WRONG).assertDoesNotExist()
    }

    @Test
    fun `nothing typed while a code is being checked changes it`() {
        show(ApproveDeviceUiState.EnterCode())
        composeRule.onNodeWithTag(CODE_FIELD_TAG).performTextInput("K7QF2M9X")
        state = ApproveDeviceUiState.EnterCode(isChecking = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(CODE_FIELD_TAG).performTextReplacement("AAAA")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Q", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `without a connection the typed code can be sent again`() {
        show(ApproveDeviceUiState.EnterCode())
        composeRule.onNodeWithTag(CODE_FIELD_TAG).performTextInput("K7QF2M9X")
        state = ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.NO_SERVER)
        composeRule.waitForIdle()
        tap("Try again")

        done shouldContainExactly ["code K7QF2M9X", "code K7QF2M9X"]
    }

    @Test
    fun `an expired scan leads to typing the new code`() {
        show(ApproveDeviceUiState.EnterCode(problem = DeviceCodeProblem.EXPIRED))

        composeRule.onNodeWithText("Type the new code here, or scan it.").assertExists()
        composeRule.onNodeWithText("That code has expired. Your TV is showing a newer one.").assertExists()
        composeRule.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test
    fun `a scanned code that couldn't be looked up can be tried again`() {
        show(ApproveDeviceUiState.LookingUp(DeviceCodeProblem.TOO_MANY_TRIES))

        composeRule.onNodeWithText("Too many tries").assertExists()
        tap("Try again")
        tap("Close")
        done shouldContainExactly ["retry", "close"]
    }

    @Test
    fun `another server's code names both servers`() {
        show(ApproveDeviceUiState.OtherServer(theirs = "Kit", ours = "Home"))

        composeRule.onNodeWithText("This code is for Kit").assertExists()
        composeRule.onNodeWithText("You’re signed in to Home on this phone, so nothing was sent.").assertExists()
        composeRule.onNodeWithText("Someone who is signed in to Kit can scan it instead.").assertExists()
    }

    @Test
    fun `someone without a PIN is led to making one, or not now`() {
        show(ApproveDeviceUiState.PinNeeded(TV, personId = "u1", personName = "Simon Ashby"))

        composeRule.onNodeWithText("Other people use Living Room TV. A PIN keeps your library yours.").assertExists()
        tap("Make a PIN")
        tap("Not now")
        done shouldContainExactly ["pin", "close"]
    }

    private companion object {
        const val WRONG = "That code isn’t right, or it has expired. Check the one on your TV."
        val TV = DeviceToApprove(name = "Living Room TV", platform = "Android", deviceType = "tv")
        val QUESTION =
            ApproveDeviceUiState.Asking(
                device = TV,
                personId = "u1",
                personName = "Simon Ashby",
                serverName = "Home",
                code = "K7QF-2M9X",
            )
    }
}
