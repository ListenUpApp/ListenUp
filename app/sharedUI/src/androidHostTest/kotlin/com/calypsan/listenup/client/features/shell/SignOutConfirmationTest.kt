package com.calypsan.listenup.client.features.shell

import kotlinx.coroutines.CompletableDeferred
import androidx.compose.ui.test.assertIsNotEnabled
import com.calypsan.listenup.client.design.PersonSigningOut
import com.calypsan.listenup.client.design.SIGN_OUT_ANYWAY
import com.calypsan.listenup.client.design.UNSENT_TEXT
import com.calypsan.listenup.client.design.UNSENT_TITLE
import com.calypsan.listenup.client.design.components.UnsentChangesDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher.Companion.expectValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.design.components.UserAvatarMenu
import com.calypsan.listenup.client.features.shell.components.AppNavigationSuite
import com.calypsan.listenup.client.features.shell.components.SignOutConfirmationHost
import com.calypsan.listenup.client.features.shell.components.rememberSignOutConfirmation
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Both of the shell's sign-out paths — the rail's Logout and the avatar menu's "Sign out" — ask
 * the one question before signing out, wired exactly as `AppShell` wires them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SignOutConfirmationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val person = PersonSigningOut()

    @Test
    fun railLogoutAsksBeforeSigningOut() {
        setShell()

        composeRule.onNodeWithText("Logout").performClick()

        composeRule.onNodeWithText(SIGN_OUT_BODY).assertIsDisplayed()
        person.signOuts shouldBe 0
    }

    @Test
    fun avatarMenuSignOutAsksBeforeSigningOut() {
        setShell(avatarMenuOpen = true)

        composeRule.onNode(hasText("Sign out") and hasClickAction()).performClick()

        composeRule.onNodeWithText(SIGN_OUT_BODY).assertIsDisplayed()
        person.signOuts shouldBe 0
    }

    @Test
    fun confirmingSignsOutOnce() {
        setShell()

        composeRule.onNodeWithText("Logout").performClick()
        signOutButton().performClick()
        composeRule.waitForIdle()

        person.signOuts shouldBe 1
        composeRule.onNodeWithText(SIGN_OUT_BODY).assertDoesNotExist()
    }

    @Test
    fun cancellingStaysSignedIn() {
        setShell()

        composeRule.onNodeWithText("Logout").performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        person.signOuts shouldBe 0
        composeRule.onNodeWithText(SIGN_OUT_BODY).assertDoesNotExist()
    }

    @Test
    fun itStaysBusyWhileWhatIsWaitingIsSent() {
        val answer = CompletableDeferred<Unit>()
        person.answer = answer
        setShell()

        composeRule.onNodeWithText("Logout").performClick()
        signOutButton().performClick()

        composeRule.onNodeWithText(SIGN_OUT_BODY).assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsNotEnabled()
        signOutButton().assertDoesNotExist()
        assertSaysItIsChecking()

        answer.complete(Unit)
        composeRule.waitForIdle()
        person.signOuts shouldBe 1
        composeRule.onNodeWithText(SIGN_OUT_BODY).assertDoesNotExist()
        composeRule.onNodeWithText(UNSENT_TITLE).assertDoesNotExist()
    }

    @Test
    fun whatCantBeSentIsAskedAboutBeforeItIsLost() {
        person.hasUnsent = true
        setShell()

        composeRule.onNodeWithText("Logout").performClick()
        signOutButton().performClick()

        composeRule.onNodeWithText(SIGN_OUT_BODY).assertDoesNotExist()
        composeRule.onNodeWithText(UNSENT_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(UNSENT_TEXT).assertIsDisplayed()
        person.signOuts shouldBe 0

        val answer = CompletableDeferred<Unit>()
        person.answer = answer
        composeRule.onNodeWithText(SIGN_OUT_ANYWAY).performClick()
        assertSaysItIsChecking()

        answer.complete(Unit)
        composeRule.waitForIdle()
        person.signOuts shouldBe 1
        composeRule.onNodeWithText(UNSENT_TITLE).assertDoesNotExist()
    }

    @Test
    fun cancellingTheSecondQuestionStaysSignedInAndItAsksAgainNextTime() {
        person.hasUnsent = true
        setShell()

        repeat(2) {
            composeRule.onNodeWithText("Logout").performClick()
            signOutButton().performClick()
            composeRule.onNodeWithText("Cancel").performClick()
            composeRule.onNodeWithText(UNSENT_TITLE).assertDoesNotExist()
        }

        person.signOuts shouldBe 0
    }

    @Test
    fun theQuestionIsStillThereOnceTheScreenIsBuiltAgain() {
        person.hasUnsent = true
        person.signingOut.start()
        setShell()

        composeRule.onNodeWithText(UNSENT_TITLE).assertIsDisplayed()
    }

    /** To a screen reader, which can't see the indicator turn. */
    private fun assertSaysItIsChecking() {
        composeRule
            .onNode(hasContentDescription("Checking…") and hasClickAction())
            .assertIsNotEnabled()
            .assert(expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    private fun signOutButton() = composeRule.onNode(hasText("Sign out") and hasClickAction())

    private fun setShell(avatarMenuOpen: Boolean = false) {
        composeRule.setContent {
            MaterialTheme {
                val signOutConfirmation = rememberSignOutConfirmation()
                var avatarMenuExpanded by remember { mutableStateOf(avatarMenuOpen) }
                Column {
                    UserAvatarMenu(
                        user = null,
                        expanded = avatarMenuExpanded,
                        onExpandedChange = { avatarMenuExpanded = it },
                        onMyProfileClick = {},
                        onSignOutClick = signOutConfirmation::request,
                    )
                    AppNavigationSuite(
                        navType = ShellNavType.RailExpanded,
                        currentDestination = ShellDestination.Home,
                        onDestinationSelected = {},
                        onSignOutRequest = signOutConfirmation::request,
                    )
                }
                SignOutConfirmationHost(signOutConfirmation, person.signingOut)
                UnsentChangesDialog(person.signingOut)
            }
        }
    }

    private companion object {
        const val SIGN_OUT_BODY =
            "Are you sure you want to sign out? You'll need to sign in again to access your library."
    }
}
