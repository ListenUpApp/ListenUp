package com.calypsan.listenup.client.features.auth

import com.calypsan.listenup.client.features.invite.CodeEntryStep
import io.kotest.matchers.collections.shouldBeEmpty
import androidx.compose.ui.test.performTextInput
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithContentDescription
import com.calypsan.listenup.client.presentation.auth.LoginErrorType
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performImeAction
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.api.dto.invite.InvitePreview
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.features.auth.components.AuthScaffold
import com.calypsan.listenup.client.features.connect.OnTelevision
import com.calypsan.listenup.client.features.invite.ClaimStep
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.tv.press
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordUiState
import com.calypsan.listenup.client.presentation.auth.LoginUiState
import com.calypsan.listenup.client.presentation.auth.PendingApprovalUiState
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.roundToInt

/** The forms made for a phone, on a television and worked with nothing but a remote's keys. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
class TvFormsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show(form: @Composable () -> Unit) {
        composeRule.setContent { ListenUpTheme(darkTheme = true, dynamicColor = false) { OnTelevision(form) } }
        composeRule.waitForIdle()
    }

    private fun picture(name: String) {
        System.getenv("LU_SNAPSHOT_DIR")?.ifBlank { null }?.let { composeRule.savePicture(File(it, "$name.png")) }
    }

    /** Goes [key] until [text] has the focus, which nothing on the way may lose or take out of view. */
    private fun goTo(
        text: String,
        key: String = "Down",
    ) {
        repeat(MOST_PRESSES) {
            val here = composeRule.onNode(isFocused()).fetchSemanticsNode()
            withClue("the focus is cut off on the way to $text") {
                here.boundsInRoot.height.roundToInt() shouldBe here.size.height
            }
            if (composeRule.onAllNodes(isFocused() and hasText(text)).fetchSemanticsNodes().isNotEmpty()) return
            composeRule.press(key)
        }
        composeRule.onNodeWithText(text).assertIsFocused()
    }

    @Composable
    private fun SignIn(state: LoginUiState = LoginUiState.Idle) =
        AuthScaffold(title = "Sign in", onBack = { calls += "back" }) {
            LoginFields(state = state, onSubmit = { _, _ -> calls += "sign in" })
            LoginFooter(
                openRegistration = true,
                onRegister = { calls += "register" },
                onChangeServer = { calls += "change server" },
                showRootReset = false,
                onClaimInvite = { calls += "invite" },
            )
        }

    @Test
    fun `the password form starts on its first field, and Down reaches Sign in and what is under it`() {
        show { SignIn() }
        composeRule.onNodeWithText("Email").assertIsFocused()
        picture("android-tv-password-form")
        composeRule.press("Down")
        composeRule.onNodeWithText("Password").assertIsFocused()
        goTo("Sign in")
        picture("android-tv-password-form-sign-in")
        composeRule.press("OK")
        goTo("Change server")
        picture("android-tv-password-form-end")
        composeRule.press("OK")
        calls shouldContainExactly ["sign in", "change server"]
    }

    @Test
    fun `an icon in a field stands in from its edge, as on a phone`() {
        show { SignIn() }
        val field = composeRule.onNodeWithText("Password").fetchSemanticsNode().boundsInRoot
        val label = composeRule.onNodeWithText("Password", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val room = with(composeRule.density) { 48.dp.toPx() }
        label.left - field.left shouldBeGreaterThanOrEqual room
        val eye = composeRule.onNodeWithContentDescription("Show password").fetchSemanticsNode().boundsInRoot
        (field.right - eye.center.x).roundToInt() shouldBe (room / 2).roundToInt()
    }

    @Test
    fun `Sign in keeps the focus while the server answers and when it says no`() {
        var state by mutableStateOf<LoginUiState>(LoginUiState.Idle)
        show { SignIn(state) }
        composeRule.onNodeWithText("Password").performImeAction()
        composeRule.waitForIdle()
        calls shouldContainExactly ["sign in"]
        for (next in listOf(LoginUiState.Loading, LoginUiState.Error(LoginErrorType.InvalidCredentials))) {
            state = next
            composeRule.waitForIdle()
            composeRule.onNode(isFocused() and !hasSetTextAction()).assertExists()
        }
        composeRule.onNode(isFocused() and hasText("Sign in")).assertExists()
    }

    @Test
    fun `asking for an account starts on the first name and scrolls to the last field`() {
        show {
            AuthScaffold(title = "Request an account", subtitle = "An admin says yes or no.", onBack = {}) {
                CreateAccountFields(
                    isLoading = false,
                    validationField = null,
                    submitLabel = "Request account",
                    requirePasswordMatch = false,
                    onSubmit = { _, _, _, _, _ -> calls += "request" },
                )
            }
        }
        composeRule.onNodeWithText("First name").assertIsFocused()
        picture("android-tv-request-account")
        goTo("Request account")
        picture("android-tv-request-account-end")
    }

    @Test
    fun `Done on an empty field keeps the focus there`() {
        show {
            ForgotPasswordContent(
                state = ForgotPasswordUiState.EnterEmail,
                onBack = {},
                onRequestReset = { calls += "reset" },
                onCheckStatus = {},
                onCompleteReset = { _, _ -> },
                onRetry = {},
            )
        }
        composeRule.onNodeWithText("Email").performImeAction()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Email").assertIsFocused()
        calls.shouldBeEmpty()
    }

    @Test
    fun `Done on an invite's code goes on to its button, or stays where there is no code yet`() {
        show { CodeEntryStep(onCodeEntered = { calls += it }, onCancel = {}) }
        val field = composeRule.onNode(hasSetTextAction())
        field.performImeAction()
        composeRule.waitForIdle()
        field.assertIsFocused()
        field.performTextInput("JUNIPER")
        field.performImeAction()
        composeRule.waitForIdle()
        composeRule.onNode(isFocused() and hasText("Continue")).assertExists()
        calls shouldContainExactly ["JUNIPER"]
    }

    @Test
    fun `waiting for a new password starts on its only button, in full view`() {
        show {
            ForgotPasswordContent(
                state = ForgotPasswordUiState.AwaitingApproval(ticketId = "7F2A"),
                onBack = {},
                onRequestReset = {},
                onCheckStatus = { calls += "check" },
                onCompleteReset = { _, _ -> },
                onRetry = {},
            )
        }
        goTo("Check status")
        picture("android-tv-forgot-waiting")
        composeRule.press("OK")
        calls shouldContainExactly ["check"]
    }

    @Test
    fun `an invite starts on the first name, not on the way back`() {
        show {
            ClaimStep(
                preview =
                    InvitePreview(
                        displayName = "Theo Marsh",
                        email = "theo@example.com",
                        invitedByName = "Ines Varga",
                        serverName = "Juniper House",
                        valid = true,
                    ),
                onClaim = { _, _, _ -> },
                onCancel = {},
            )
        }
        composeRule.onNodeWithText("First name").assertIsFocused()
        picture("android-tv-invite")
        goTo("Password")
    }

    @Test
    fun `waiting for approval starts on asking again, and both buttons can be reached`() {
        show {
            PendingApprovalContent(
                state = PendingApprovalUiState.Waiting,
                email = "theo@example.com",
                onCheckStatus = { calls += "check" },
                onSignIn = {},
                onCancel = { calls += "cancel" },
            )
        }
        goTo("Check status")
        picture("android-tv-waiting-for-approval")
        composeRule.press("OK")
        goTo("Cancel registration")
        composeRule.press("OK")
        calls shouldContainExactly ["check", "cancel"]
    }

    private companion object {
        const val MOST_PRESSES = 8
    }
}
