package com.calypsan.listenup.client.features.profiles

import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.calypsan.listenup.client.design.text.ThemedFor
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.PeopleQuestion
import com.calypsan.listenup.client.presentation.profiles.PinProblem
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What each screen outside a library offers, and what pressing it asks for. */
@Config(qualifiers = "w412dp-h915dp")
@RunWith(RobolectricTestRunner::class)
class ProfileScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()
    private val ines = ProfileFace(id = "a", name = "Ines Varga", userId = "u1")
    private val theo = ProfileFace(id = "b", name = "Theo Marsh", userId = "u2", needsSignIn = true)

    private fun people(state: DeviceScreen.People) =
        composeRule.setContent {
            ThemedFor(rtl = false) {
                PeopleScreen(
                    state = state,
                    device = "phone",
                    actions =
                        PeopleActions(
                            choose = { calls += "choose $it" },
                            add = { calls += "add $it" },
                            askToRemove = { calls += "remove $it" },
                            yes = { calls += "yes" },
                            no = { calls += "no" },
                            noticeShown = { calls += "shown" },
                        ),
                )
            }
        }

    @Test
    fun `everyone is there, and someone can be added`() {
        people(DeviceScreen.People([ines, theo], offersNewAccount = false))
        composeRule.onNodeWithText("Sign in again").assertExists()
        composeRule.onNodeWithText("Create a new account").assertDoesNotExist()
        composeRule.onNodeWithText("Ines Varga").performClick()
        composeRule.onNodeWithText("Add profile").performClick()
        calls shouldContainExactly ["choose a", "add false"]
    }

    @Test
    fun `a long press removes, and so does managing`() {
        people(DeviceScreen.People([ines, theo], offersNewAccount = true))
        composeRule.onNodeWithText("Ines Varga").performTouchInput { longClick() }
        composeRule.onNodeWithText("Manage profiles").performClick()
        composeRule.onNodeWithText("Add profile").assertDoesNotExist()
        composeRule.onNodeWithText("Theo Marsh").performClick()
        calls shouldContainExactly ["remove a", "remove b"]
    }

    @Test
    fun `losing unsent changes is asked about in its own words`() {
        people(
            DeviceScreen.People(
                [ines],
                offersNewAccount = false,
                question = PeopleQuestion.Remove(ines, losesChanges = true),
            ),
        )
        composeRule.onNodeWithText("Remove Ines anyway?").assertExists()
        composeRule.onNodeWithText("Remove anyway").performClick()
        calls shouldContainExactly ["yes"]
    }

    private fun enterPin(state: DeviceScreen.EnterPin) =
        composeRule.setContent {
            ThemedFor(rtl = false) {
                EnterPinScreen(
                    state = state,
                    device = "phone",
                    onPin = { calls += it },
                    onForgot = { calls += "forgot" },
                    onTryAgain = { calls += "again" },
                    onBack = { calls += "back" },
                )
            }
        }

    @Test
    fun `the fourth digit sends the PIN`() {
        enterPin(DeviceScreen.EnterPin(ines))
        for (digit in ["4", "7", "1"]) composeRule.onNodeWithText(digit).performClick()
        calls.size shouldBe 0
        composeRule.onNodeWithText("9").performClick()
        calls shouldContainExactly ["4719"]
    }

    @Test
    fun `a wrong PIN says how many tries are left, and can be forgotten`() {
        enterPin(DeviceScreen.EnterPin(ines, problem = PinProblem.Wrong(triesLeft = 2, isOffline = false)))
        composeRule.onNodeWithText("That’s not it. 2 tries left.").assertExists()
        composeRule.onNodeWithText("Forgot PIN?").performClick()
        calls shouldContainExactly ["forgot"]
    }

    @Test
    fun `nothing can be typed or left while a PIN is checked`() {
        enterPin(DeviceScreen.EnterPin(ines, isChecking = true))
        composeRule.onNodeWithContentDescription("Back").assertIsNotEnabled()
        composeRule.onNodeWithText("4").assertIsNotEnabled()
    }

    @Test
    fun `a PIN changed on another device is asked for as such`() {
        enterPin(DeviceScreen.EnterPin(ines, isNewPin = true))
        composeRule.onNodeWithText("Your PIN was changed on another device. Enter the new one.").assertExists()
    }

    private fun enterPassword(state: DeviceScreen.EnterPassword) =
        composeRule.setContent {
            ThemedFor(rtl = false) {
                EnterPasswordScreen(
                    state = state,
                    device = "phone",
                    onPassword = { calls += it },
                    onForgotPassword = { calls += "forgot" },
                    onBack = { calls += "back" },
                )
            }
        }

    @Test
    fun `a locked profile says how else to get in, and a forgotten password can be reset`() {
        enterPassword(DeviceScreen.EnterPassword(ines, PasswordReason.TOO_MANY_TRIES))
        composeRule
            .onNodeWithText(
                "Or change your PIN in ListenUp on another device, and this screen will ask for the new one.",
            ).assertExists()
        composeRule.onNodeWithText("Forgot password?").performClick()
        calls shouldContainExactly ["forgot"]
    }

    @Test
    fun `offline a forgotten password can't be reset`() {
        enterPassword(DeviceScreen.EnterPassword(ines, PasswordReason.FORGOT_PIN, isOnline = false))
        composeRule.onNodeWithText("Forgot password?").assertDoesNotExist()
    }

    @Test
    fun `a PIN that can't be checked offers another try instead of a keypad`() {
        enterPin(DeviceScreen.EnterPin(ines, problem = PinProblem.CantCheck))
        composeRule.onNodeWithText("Forgot PIN?").assertDoesNotExist()
        composeRule.onNodeWithText("Try again").performClick()
        calls shouldContainExactly ["again"]
    }
}
