package com.calypsan.listenup.client.navigation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How a stored sign-in that couldn't be read at launch comes back to a listener on the sign-in screen. */
@RunWith(RobolectricTestRunner::class)
class SignInEffectsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val listener = AuthState.Authenticated(UserId("u1"), SessionId("s1"))
    private val states = MutableStateFlow<AuthState>(AuthState.NeedsLogin(storedSignInUnreadable = true))
    private var readable = false
    private val decision =
        SignInDecision(
            auth =
                mock<AuthSession>().also { auth ->
                    every { auth.authState } calls { states }
                    everySuspend { auth.initializeAuthState() } calls { if (readable) states.value = listener }
                    everySuspend { auth.askAgainIfNotSetUp() } returns Unit
                },
            scope = CoroutineScope(Dispatchers.Unconfined),
        )

    @Test
    fun `coming back to the app tries the stored sign-in again`() {
        val app =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
        composeRule.runOnUiThread { app.lifecycle.currentState = Lifecycle.State.RESUMED }
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides app) { DecideSignInWhileOnScreen(decision) }
        }
        composeRule.waitForIdle()
        states.value shouldBe AuthState.NeedsLogin(storedSignInUnreadable = true)

        readable = true
        composeRule.runOnUiThread {
            app.lifecycle.currentState = Lifecycle.State.CREATED
            app.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        composeRule.waitForIdle()

        states.value shouldBe listener
    }

    @Test
    fun `a stored sign-in waits for as long as the listener is signing in by hand`() {
        var isInUse by mutableStateOf(true)
        composeRule.setContent { HoldStoredSignInWhile(isInUse, decision) }
        composeRule.waitForIdle()
        readable = true

        decision.start()
        states.value shouldBe AuthState.NeedsLogin(storedSignInUnreadable = true)

        isInUse = false
        composeRule.waitForIdle()
        decision.start()
        states.value shouldBe listener
    }
}
