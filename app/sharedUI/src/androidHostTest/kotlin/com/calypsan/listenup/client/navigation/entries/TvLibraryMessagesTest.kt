package com.calypsan.listenup.client.navigation.entries

import kotlinx.coroutines.CompletableDeferred
import com.calypsan.listenup.client.design.PersonSigningOut
import com.calypsan.listenup.client.design.UNSENT_TEXT
import com.calypsan.listenup.client.design.UNSENT_TITLE
import io.kotest.matchers.shouldBe
import com.calypsan.listenup.client.presentation.profiles.LeaveToAdd
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.design.DeviceProfiles
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.ComponentActivity
import io.kotest.matchers.collections.shouldBeEmpty
import com.calypsan.listenup.client.presentation.startup.LibraryReadiness
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Modifier
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.calypsan.listenup.client.features.connect.OnTelevision
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.features.tv.Remote
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** What a television says when there is no library to show, worked with nothing but a remote's keys. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
class TvLibraryMessagesTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val person = PersonSigningOut(onSignedOut = { calls += "out" })
    private var readiness by mutableStateOf<LibraryReadiness>(LibraryReadiness.Ready)

    private fun show(content: @Composable () -> Unit) {
        composeRule.showForPicture(isDark = false) { OnTelevision(content) }
        composeRule.waitForIdle()
    }

    /** The picture's frame has a window root of its own, so the keys go to what is focused. */
    private fun press(vararg keys: String) {
        for (key in keys) {
            composeRule.onNode(isFocused()).performKeyInput { pressKey(Remote.getValue(key)) }
            composeRule.waitForIdle()
        }
    }

    private fun picture(name: String) {
        System.getenv("LU_SNAPSHOT_DIR")?.ifBlank { null }?.let { composeRule.savePicture(File(it, "$name.png")) }
    }

    private fun text(text: String) = composeRule.onNodeWithText(text)

    @Test
    fun `a server without a library sends for a computer, and can be asked again or left`() {
        show { NoLibraryScreen(onTryAgain = { calls += "again" }, signingOut = person.signingOut) }
        text("Finish setting up on a computer").assertIsDisplayed()
        text("Try again").assertIsFocused()
        picture("android-tv-no-library")
        press("OK", "Right", "OK")
        calls shouldContainExactly ["again", "out"]
    }

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun showNoLibrary(isShared: Boolean) =
        show {
            val profiles =
                DeviceProfiles(
                    isShared = isShared,
                    firstName = "Ines",
                    device = "TV",
                    switchProfile = { calls += "switch" },
                    signingOut = person.signingOut,
                    leaveToAdd = { LeaveToAdd.NOT_NOW },
                )
            CompositionLocalProvider(LocalDeviceProfiles provides profiles) {
                NoLibraryYet(readiness, onTryAgain = { calls += "again" }, signingOut = person.signingOut)
            }
        }

    @Test
    fun `while the server is asked again no key signs out behind the loader, and Back still leads to the others`() {
        readiness = LibraryReadiness.NeedsSetup
        showNoLibrary(isShared = true)
        press("OK")
        become(LibraryReadiness.Checking)
        press("Right", "OK")
        calls shouldContainExactly ["again"]
        back()
        calls shouldContainExactly ["again", "switch"]
        become(LibraryReadiness.NeedsSetup)
        text("Try again").assertIsFocused()
    }

    @Test
    fun `Back leads to the others from a check that failed too`() {
        readiness = LibraryReadiness.CheckFailed
        showNoLibrary(isShared = true)
        back()
        calls shouldContainExactly ["switch"]
    }

    @Test
    fun `on a television of one's own Back leaves the app`() {
        readiness = LibraryReadiness.NeedsSetup
        showNoLibrary(isShared = false)
        composeRule.activity.onBackPressedDispatcher.hasEnabledCallbacks() shouldBe false
    }

    @Test
    fun `what can't be sent is asked about before it is lost, and starts from the safe answer`() {
        person.hasUnsent = true
        show { NoLibraryScreen(onTryAgain = { calls += "again" }, signingOut = person.signingOut) }
        press("Right", "OK")
        text(UNSENT_TITLE).assertIsDisplayed()
        text(UNSENT_TEXT).assertIsDisplayed()
        text("Cancel").assertIsFocused()
        press("OK")
        text(UNSENT_TITLE).assertDoesNotExist()
        text("Try again").assertIsFocused()
        calls.shouldBeEmpty()

        press("Right", "OK", "Right", "OK")
        calls shouldContainExactly ["out"]
    }

    @Test
    fun `Back from that question means Cancel, and doesn't lead to the others`() {
        person.hasUnsent = true
        readiness = LibraryReadiness.CheckFailed
        showNoLibrary(isShared = true)
        press("Right", "OK")
        text(UNSENT_TITLE).assertIsDisplayed()
        back()
        text(UNSENT_TITLE).assertDoesNotExist()
        text("Try again").assertIsFocused()
        calls.shouldBeEmpty()
    }

    @Test
    fun `while what is waiting is sent it says so, and a second press does nothing`() {
        val answer = CompletableDeferred<Unit>()
        person.answer = answer
        show { NoLibraryScreen(onTryAgain = { calls += "again" }, signingOut = person.signingOut) }
        press("Right", "OK")
        text("Checking…").assertIsFocused()
        press("OK")
        answer.complete(Unit)
        composeRule.waitForIdle()
        calls shouldContainExactly ["out"]
    }

    private fun showGate() =
        show {
            TvLibraryGate(readiness, onTryAgain = { calls += "again" }, signingOut = person.signingOut) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                RemoteButton("Middlemarch", onClick = { calls += "play" }, modifier = Modifier.focusRequester(focus))
            }
        }

    private fun become(next: LibraryReadiness) {
        readiness = next
        composeRule.waitForIdle()
    }

    @Test
    fun `a check that failed takes the library's place, so that no key starts a book behind it`() {
        showGate()
        text("Middlemarch").assertIsFocused()
        become(LibraryReadiness.CheckFailed)

        text("Middlemarch").assertDoesNotExist()
        text("Try again").assertIsFocused()
        picture("android-tv-check-failed")
        press("OK", "Left", "Up", "Down", "Right", "OK")
        calls shouldContainExactly ["again", "out"]
    }

    @Test
    fun `asking again keeps the library back until there is an answer, and it takes the focus then`() {
        readiness = LibraryReadiness.CheckFailed
        showGate()
        become(LibraryReadiness.Checking)
        text("Middlemarch").assertDoesNotExist()
        become(LibraryReadiness.Ready)
        text("Middlemarch").assertIsFocused()
    }

    @Test
    fun `a library checked again stays where it was, and OK does nothing until then`() {
        showGate()
        become(LibraryReadiness.Checking)
        press("OK")
        calls.shouldBeEmpty()
        become(LibraryReadiness.Ready)
        text("Middlemarch").assertIsFocused()
        press("OK")
        calls shouldContainExactly ["play"]
    }
}
