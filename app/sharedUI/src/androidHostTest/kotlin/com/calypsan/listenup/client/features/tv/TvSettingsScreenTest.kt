package com.calypsan.listenup.client.features.tv

import kotlinx.coroutines.CompletableDeferred
import io.kotest.matchers.collections.shouldBeEmpty
import com.calypsan.listenup.client.design.PersonSigningOut
import com.calypsan.listenup.client.design.SIGN_OUT_ANYWAY
import com.calypsan.listenup.client.design.UNSENT_TEXT
import com.calypsan.listenup.client.design.UNSENT_TITLE
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher.Companion.expectValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.settings.LicenseRow
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings on a television, worked with nothing but a remote's keys. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvSettingsScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val person = PersonSigningOut(onSignedOut = { calls += "sign out" })
    private var settings by mutableStateOf(
        TvSettings(
            skipBackSec = 10,
            skipForwardSec = 90,
            speed = 1.25f,
            sleepMinutes = 30,
            canTurnSleepOff = true,
            rewindsOnResume = true,
            serverName = "Home",
            serverVersion = "0.21.4",
            appVersion = "0.21.5",
        ),
    )
    private val frame = TvPageFrame(playing = null, isCovered = false, leave = { calls += "leave" })

    private fun show(isShared: Boolean = true) {
        val switchProfile = { calls += "switch" }
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                RoomTheme {
                    TvSettingsScreen(
                        settings = settings,
                        name = "Ines",
                        picture = null,
                        actions =
                            TvSettingsActions(
                                skipBack = { calls += "back $it" },
                                skipForward = { calls += "forward $it" },
                                speed = { calls += "speed $it" },
                                sleep = { calls += "sleep ${it ?: "off"}" },
                                rewindOnResume = { isOn ->
                                    calls += "rewind $isOn"
                                    settings = settings.copy(rewindsOnResume = isOn)
                                },
                                openLicenses = { calls += "licenses" },
                                signingOut = person.signingOut,
                                switchProfile = if (isShared) switchProfile else null,
                            ),
                        frame = frame,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(vararg keys: String) = composeRule.press(*keys)

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun assertOn(text: String) {
        composeRule.onNode(hasText(text) and isFocused()).assertExists()
    }

    @Test
    fun `it opens on the first setting and says what each one is`() {
        show()
        assertOn("Skip back")
        for (value in ["10 seconds", "90 seconds", "1.25×", "30 minutes", "On", "Home", "0.21.4", "0.21.5"]) {
            composeRule.onNodeWithText(value).assertIsDisplayed()
        }
    }

    @Test
    fun `a pad opens on the choice in use, and choosing closes it`() {
        show()
        press("Down", "OK")
        assertOn("90 sec")
        press("Right", "OK")
        calls shouldContainExactly ["forward 120"]
        assertOn("Skip forward")
    }

    @Test
    fun `back closes the pad and changes nothing`() {
        show()
        press("OK")
        back()
        assertOn("Skip back")
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    fun `the usual sleep timer can be turned off`() {
        show()
        press("Down", "Down", "Down", "OK")
        assertOn("30 minutes")
        press("Up", "Up", "OK")
        calls shouldContainExactly ["sleep off"]
    }

    @Test
    fun `a server that can't keep Off isn't offered it`() {
        settings = settings.copy(canTurnSleepOff = false)
        show()
        press("Down", "Down", "Down", "OK")
        composeRule.onNodeWithText("Off").assertDoesNotExist()
    }

    @Test
    fun `rewind on resume changes where it stands`() {
        show()
        press("Down", "Down", "Down", "Down", "OK")
        assertOn("Off")
        calls shouldContainExactly ["rewind false"]
    }

    @Test
    fun `right goes to this television, and signing out offers the gentler way first`() {
        show()
        press("Right")
        assertOn("Open source licenses")
        press("Down", "OK")
        composeRule.onNodeWithText("Sign out Ines?").assertExists()
        assertOn("Switch profile instead")
        press("Down", "OK")
        calls shouldContainExactly ["sign out"]
    }

    @Test
    fun `alone on a television, there is nobody to switch to`() {
        show(isShared = false)
        press("Right", "Down", "OK")
        composeRule.onNodeWithText("Switch profile instead").assertDoesNotExist()
        composeRule.onNodeWithText("Other profiles stay", substring = true).assertDoesNotExist()
        assertOn("Cancel")
        press("OK")
        assertOn("Sign out of this TV")
    }

    /** The key they pressed keeps the focus, says what it is doing, and can't be used meanwhile. */
    private fun assertSaysItIsChecking() {
        composeRule
            .onNode(hasText("Checking…") and isFocused())
            .assertIsNotEnabled()
            .assert(expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    private fun askToSignOut() {
        press("Right", "Down", "OK")
        press("Down", "OK")
    }

    @Test
    fun `what can't be sent is asked about before it is lost, and starts from the safe answer`() {
        person.hasUnsent = true
        show()
        askToSignOut()
        composeRule.onNodeWithText(UNSENT_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(UNSENT_TEXT).assertIsDisplayed()
        composeRule.onNodeWithText("Switch profile instead").assertDoesNotExist()
        assertOn("Cancel")
        calls.shouldBeEmpty()

        press("Down")
        assertOn(SIGN_OUT_ANYWAY)
        val answer = CompletableDeferred<Unit>()
        person.answer = answer
        press("OK")
        assertSaysItIsChecking()
        composeRule.onNodeWithText("Cancel").assertIsNotEnabled()

        answer.complete(Unit)
        composeRule.waitForIdle()
        calls shouldContainExactly ["sign out"]
    }

    @Test
    fun `Cancel and Back both keep them signed in, on the setting they came from`() {
        person.hasUnsent = true
        show()
        askToSignOut()
        press("OK")
        composeRule.onNodeWithText(UNSENT_TITLE).assertDoesNotExist()
        assertOn("Sign out of this TV")

        press("OK", "Down", "OK")
        composeRule.onNodeWithText(UNSENT_TITLE).assertIsDisplayed()
        back()
        composeRule.onNodeWithText(UNSENT_TITLE).assertDoesNotExist()
        assertOn("Sign out of this TV")
        calls.shouldBeEmpty()
    }

    @Test
    fun `while what is waiting is sent it says so, and no key does anything else`() {
        val answer = CompletableDeferred<Unit>()
        person.answer = answer
        show()
        askToSignOut()
        assertSaysItIsChecking()
        for (other in ["Switch profile instead", "Cancel"]) composeRule.onNodeWithText(other).assertIsNotEnabled()
        press("OK", "Up", "OK", "Down", "Down", "OK")
        back()
        composeRule.onNodeWithText("Sign out Ines?").assertIsDisplayed()
        calls.shouldBeEmpty()

        answer.complete(Unit)
        composeRule.waitForIdle()
        calls shouldContainExactly ["sign out"]
    }

    @Test
    @Config(fontScale = 1.3f)
    fun `with larger words it is still one page`() {
        show()
        composeRule.onNodeWithText("Sign out of this TV").assertIsDisplayed()
        composeRule.onNodeWithText("Everything else is on a phone or the web.").assertIsDisplayed()
    }

    @Test
    fun `licences open, and coming back finds the one that was open`() {
        val licenses =
            (1..40).map {
                LicenseRow("id$it", "Library $it.", version = "1.$it", spdxId = "MIT", licenseText = "Words of $it.")
            }
        var opened by mutableStateOf<LicenseRow?>(null)
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                val pages = rememberSaveableStateHolder()
                RoomTheme {
                    val license = opened
                    if (license == null) {
                        pages.SaveableStateProvider("list") { TvLicensesPage(licenses, frame, open = { opened = it }) }
                    } else {
                        TvLicensePage(license, frame.copy(leave = { opened = null }))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertOn("Library 1.")
        press("Down", "Down", "OK")
        composeRule.onNodeWithText("Words of 3.").assertExists()
        back()
        assertOn("Library 3.")
    }
}
