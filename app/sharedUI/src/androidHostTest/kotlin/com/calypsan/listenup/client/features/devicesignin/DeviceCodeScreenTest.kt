package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.presentation.auth.DeviceCodeUiState
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The code a TV shows, on a screen worked with a remote: where the focus is, is what OK does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class DeviceCodeScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val done = mutableListOf<String>()
    private var state by mutableStateOf<DeviceCodeUiState>(CODE)

    private fun show(first: DeviceCodeUiState) {
        state = first
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides Keys) {
                DeviceCodeScreen(
                    state = state,
                    serverName = "Home",
                    isAdding = false,
                    onPassword = { done += "password" },
                    onNewCode = { done += "new code" },
                    onWelcomed = { done += "welcomed" },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun code(spoken: String) = composeRule.onNodeWithContentDescription(spoken, substring = true)

    @Test
    fun `the code has the focus and is read out letter by letter`() {
        show(CODE)

        code("Code. K, 7, Q, F. 2, M, 9, X.").assertIsFocused()
    }

    @Test
    fun `OK on the code makes it bigger`() {
        show(CODE)

        val _ = code("Code. K, 7, Q, F").performClick()

        composeRule.onNodeWithText("Press Back when you’re done.").assertIsDisplayed()
    }

    @Test
    fun `a code that replaces another says it is new, and one that returns says it is back`() {
        show(CODE)

        state = CODE.copy(code = "ERMA-B69V", link = "https://link.listenup.audio/o?t=device&code=ERMAB69V")
        code("New code. E, R, M, A").assertExists()

        val newCode = state as DeviceCodeUiState.Showing
        state = newCode.copy(isOffline = true)
        composeRule.onNodeWithText("Can’t reach your server").assertIsDisplayed()

        state = newCode
        code("Your code is back. Code. E, R, M, A").assertExists()
    }

    @Test
    fun `without the server a password can't be checked either, and the screen says so`() {
        show(DeviceCodeUiState.CantGetCode(TransportError.NetworkUnavailable()))

        composeRule.onNodeWithText("Checking a password needs your server too.").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Use a password instead").assertIsNotEnabled().performClick()

        done shouldBe emptyList()
    }

    @Test
    fun `after a refusal the focus is on getting a new code`() {
        show(CODE)
        state = DeviceCodeUiState.Declined

        val newCode = composeRule.onNodeWithText("Get a new code")
        newCode.assertIsFocused()
        val _ = newCode.performClick()

        done shouldContainExactly ["new code"]
    }

    @Test
    fun `an approval welcomes the person by first name, then lets go`() {
        show(CODE)
        state = DeviceCodeUiState.SignedIn("u1", "Simon Hull")

        code("Signed in. Welcome, Simon.").assertExists()
        composeRule.mainClock.advanceTimeBy(2_000)
        done shouldContainExactly ["welcomed"]
    }

    @Test
    fun `waiting for a PIN from the phone keeps looking for it`() {
        var looks = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PinOnPhoneScreen(
                face = ProfileFace(id = "p1", name = "Simon Hull", userId = "u1"),
                serverName = "Home",
                isJoining = false,
                onLook = { looks++ },
                onPassword = { done += "password" },
            )
        }
        composeRule.mainClock.advanceTimeBy(9_000)

        looks shouldBe 2
        val _ = composeRule.onNodeWithText("Type Simon’s password here").performClick()
        done shouldContainExactly ["password"]
    }

    /** Nobody touches a TV, and a button only has the focus where nobody does. */
    private object Keys : InputModeManager {
        override val inputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode) = false
    }

    private companion object {
        val CODE =
            DeviceCodeUiState.Showing(
                code = "K7QF-2M9X",
                link = "https://link.listenup.audio/o?t=device&code=K7QF2M9X",
            )
    }
}
