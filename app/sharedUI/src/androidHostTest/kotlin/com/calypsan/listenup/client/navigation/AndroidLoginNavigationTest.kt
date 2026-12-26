package com.calypsan.listenup.client.navigation

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.activity.ComponentActivity
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.core.Failure
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.usecase.auth.LoginUseCase
import com.calypsan.listenup.client.domain.usecase.auth.RegisterUseCase
import com.calypsan.listenup.client.presentation.auth.LoginViewModel
import com.calypsan.listenup.client.presentation.auth.RegisterViewModel
import com.calypsan.listenup.core.SecureStorageUnavailableException
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import com.calypsan.listenup.api.error.AuthError
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.koinConfiguration
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner

/** The sign-in screens standing in for a stored sign-in: whatever the listener does in them by hand holds it back. */
@RunWith(RobolectricTestRunner::class)
class AndroidLoginNavigationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** The composable KoinApplication registers a global Koin; a later spec starting its own would fail. */
    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    private val fallback = AuthState.NeedsLogin(storedSignInUnreadable = true)
    private val listener = AuthState.Authenticated(UserId("u1"), SessionId("s1"))
    private val states = MutableStateFlow<AuthState>(fallback)
    private val auth =
        mock<AuthSession>(MockMode.autoUnit).also { auth ->
            every { auth.authState } calls { states }
            everySuspend { auth.initializeAuthState() } calls { states.value = listener }
        }
    private val decision = SignInDecision(auth, CoroutineScope(Dispatchers.Unconfined))
    private val server = mock<ServerConfig>(MockMode.autoUnit)

    private fun showSignIn() {
        val instance =
            mock<InstanceRepository> { everySuspend { getServerInfo(any()) } returns Failure(Exception("offline")) }
        composeRule.setContent {
            KoinApplication(
                configuration =
                    koinConfiguration {
                        modules(
                            module {
                                single { server }
                                single { instance }
                                single { DeviceContext(DeviceType.Phone) }
                                viewModel { LoginViewModel(LoginUseCase(mock(), auth, mock(), mock()) {}) }
                                viewModel { RegisterViewModel(RegisterUseCase(mock(), auth, mock(), mock()) {}) }
                            },
                        )
                    },
            ) {
                MaterialTheme { AndroidLoginNavigation(auth, openRegistration = true, signInDecision = decision) }
            }
        }
        composeRule.waitForIdle()
    }

    /** Tries the stored sign-in, readable again by now, and says whether it took the screen's place. */
    private fun storedSignInTakesOver(): Boolean {
        composeRule.waitForIdle()
        decision.start()
        return (states.value == listener).also { states.value = fallback }
    }

    @Test
    fun `typing a sign-in holds the stored one back, and emptying the form lets it through`() {
        showSignIn()
        storedSignInTakesOver() shouldBe true

        val email = composeRule.onNode(hasSetTextAction() and hasText("Email"))
        email.performTextInput("me@example.com")
        storedSignInTakesOver() shouldBe false

        composeRule.onNode(hasSetTextAction() and hasText("me@example.com")).performTextClearance()
        storedSignInTakesOver() shouldBe true
    }

    @Test
    fun `a screen opened from sign-in holds the stored one back until the listener is back`() {
        showSignIn()

        composeRule.onNodeWithText("Create account").performScrollTo().performClick()
        storedSignInTakesOver() shouldBe false

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        storedSignInTakesOver() shouldBe true
    }

    // Thrown on into the screen's scope, it would end the app.
    @Test
    fun `changing server while secure storage is out says so and leaves the listener where they were`() {
        everySuspend { server.disconnectFromServer() } calls { throw SecureStorageUnavailableException("server_url") }
        showSignIn()

        composeRule.onNodeWithText("Change server").performScrollTo().performClick()

        composeRule.onNodeWithText(AuthError.CredentialsUnavailable().message).assertExists()
        composeRule.onNodeWithText("Forgot password?").assertExists()
    }
}
