package com.calypsan.listenup.client.features.profiles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import com.calypsan.listenup.client.presentation.profiles.PeopleNotice
import com.calypsan.listenup.client.presentation.profiles.PeopleQuestion
import com.calypsan.listenup.client.presentation.profiles.PinProblem
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The screens outside a library, worked with nothing but a remote's keys. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class RoomProfileScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()
    private val ines = ProfileFace(id = "a", name = "Ines Varga", userId = "u1")
    private val theo = ProfileFace(id = "b", name = "Theo Marsh", userId = "u2")
    private var people by mutableStateOf(DeviceScreen.People([ines, theo], lastId = "b"))
    private var pin by mutableStateOf(DeviceScreen.EnterPin(ines))

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalInputModeManager provides Keys,
                LocalDeviceContext provides DeviceContext(DeviceType.Tv),
                content = content,
            )
        }
        composeRule.waitForIdle()
    }

    private fun showPeople() =
        show {
            PeopleScreen(
                state = people,
                device = "TV",
                actions =
                    PeopleActions(
                        choose = { calls += "choose $it" },
                        add = { calls += "add $it" },
                        askToRemove = { id ->
                            calls += "remove $id"
                            people = people.copy(question = PeopleQuestion.Remove(people.faces.first { it.id == id }))
                        },
                        yes = { calls += "yes" },
                        no = {
                            calls += "no"
                            people = people.copy(question = null)
                        },
                        noticeShown = { calls += "shown" },
                    ),
            )
        }

    private fun showPin() =
        show {
            EnterPinScreen(
                state = pin,
                device = "TV",
                onPin = { calls += it },
                onForgot = { calls += "forgot" },
                onTryAgain = { calls += "again" },
                onBack = { calls += "back" },
            )
        }

    private fun press(keys: List<Key>) {
        for (key in keys) {
            composeRule.onNode(isRoot()).performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    private fun text(text: String) = composeRule.onNodeWithText(text)

    @Test
    fun `the focus starts on whoever listened last, and OK chooses them`() {
        showPeople()
        text("Theo Marsh").assertIsFocused()
        press([Key.DirectionCenter])
        press([Key.DirectionLeft, Key.DirectionCenter])
        calls shouldContainExactly ["choose b", "choose a"]
    }

    @Test
    fun `below the faces somebody can be added`() {
        showPeople()
        press([Key.DirectionDown])
        text("Add profile").assertIsFocused()
        press([Key.DirectionCenter])
        calls shouldContainExactly ["add false"]
    }

    @Test
    fun `holding OK asks to remove, and letting go of it doesn't answer`() {
        showPeople()
        composeRule.onNode(isRoot()).performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(2_000)
        }
        composeRule.waitForIdle()
        text("Cancel").assertIsFocused()
        composeRule.onNode(isRoot()).performKeyInput { keyUp(Key.DirectionCenter) }
        composeRule.waitForIdle()
        calls shouldContainExactly ["remove b"]

        press([Key.DirectionCenter])
        calls shouldContainExactly ["remove b", "no"]
        text("Theo Marsh").assertIsFocused()
    }

    @Test
    fun `managing keeps the focus on its button, and then OK on a face removes`() {
        showPeople()
        press([Key.DirectionDown, Key.DirectionRight])
        text("Manage profiles").assertIsFocused()
        press([Key.DirectionCenter])
        text("Done").assertIsFocused()
        text("Add profile").assertDoesNotExist()
        press([Key.DirectionUp, Key.DirectionCenter])
        calls shouldContainExactly ["remove b"]
        text("This removes their library from this TV. Their account and their place in every book stay on your server.")
            .assertIsDisplayed()
    }

    @Test
    fun `what has just happened is said, then goes`() {
        people = people.copy(notice = PeopleNotice.Removed("Nadia"))
        showPeople()
        composeRule.mainClock.advanceTimeBy(7_000)
        calls shouldContain "shown"
    }

    @Test
    fun `seven people are reached one after another`() {
        val many = (1..7).map { ProfileFace(id = "$it", name = "Person $it", userId = "u$it") }
        people = DeviceScreen.People(many, lastId = "1")
        showPeople()
        repeat(6) { press([Key.DirectionRight]) }
        text("Person 7").assertIsFocused().assertIsDisplayed()
    }

    @Test
    fun `every digit starts from the 5 again`() {
        showPin()
        text("5").assertIsFocused()
        press([Key.DirectionUp])
        text("2").assertIsFocused()
        press([Key.DirectionCenter])
        text("5").assertIsFocused()
        press([Key.DirectionCenter, Key.DirectionDown, Key.DirectionCenter])
        calls.shouldBeEmpty()
        press([Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter])
        calls shouldContainExactly ["2580"]
    }

    @Test
    fun `a remote's number keys type too`() {
        showPin()
        text("You can also use the number keys on your remote.").assertIsDisplayed()
        press([Key.Four, Key.Seven, Key.One, Key.Nine])
        calls shouldContainExactly ["4719"]
    }

    @Test
    fun `while a PIN is checked nothing is typed, and the focus isn't lost`() {
        pin = DeviceScreen.EnterPin(ines, isChecking = true)
        showPin()
        press([Key.DirectionCenter, Key.Four, Key.Four, Key.Four, Key.Four])
        calls.shouldBeEmpty()
        text("5").assertIsFocused()
    }

    @Test
    fun `a wrong PIN says so where the hint was, and it can be forgotten`() {
        pin = DeviceScreen.EnterPin(ines, problem = PinProblem.Wrong(triesLeft = 1, isOffline = false))
        showPin()
        text("That’s not it. 1 try left, then you’ll need your password.").assertIsDisplayed()
        text("You can also use the number keys on your remote.").assertDoesNotExist()
        press([Key.DirectionDown, Key.DirectionDown, Key.DirectionDown])
        text("Forgot PIN?").assertIsFocused()
        press([Key.DirectionCenter])
        calls shouldContainExactly ["forgot"]
    }

    @Test
    fun `a PIN that can't be checked starts on trying again`() {
        pin = DeviceScreen.EnterPin(ines, problem = PinProblem.CantCheck)
        showPin()
        text("Try again").assertIsFocused()
        press([Key.DirectionRight, Key.DirectionCenter])
        calls shouldContainExactly ["back"]
    }

    @Test
    fun `after too many tries the keyboard waits until it is asked for`() {
        show {
            EnterPasswordScreen(
                state = DeviceScreen.EnterPassword(ines, PasswordReason.TOO_MANY_TRIES),
                device = "TV",
                onPassword = { calls += it },
                onForgotPassword = { calls += "forgot" },
                onBack = { calls += "back" },
            )
        }
        text("Your ListenUp password").assertDoesNotExist()
        text("Type the password").assertIsFocused()
        press([Key.DirectionRight, Key.DirectionCenter])
        calls shouldContainExactly ["forgot"]

        press([Key.DirectionLeft, Key.DirectionCenter])
        text("Your ListenUp password").assertExists()
        text("Continue").assertExists()
    }

    @Test
    fun `offline there is one way on, back to the list, and no talk of downloads`() {
        show {
            EnterPasswordScreen(
                state = DeviceScreen.EnterPassword(ines, PasswordReason.TOO_MANY_TRIES, isOnline = false),
                device = "TV",
                onPassword = { calls += it },
                onForgotPassword = { calls += "forgot" },
                onBack = { calls += "back" },
            )
        }
        composeRule.onNodeWithText("downloads", substring = true).assertDoesNotExist()
        text("Back to profiles").assertIsFocused()
        press([Key.DirectionCenter])
        calls shouldContainExactly ["back"]
    }

    /** Nobody touches a TV, and a button only has the focus where nobody does. */
    private object Keys : InputModeManager {
        override val inputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
    }
}
