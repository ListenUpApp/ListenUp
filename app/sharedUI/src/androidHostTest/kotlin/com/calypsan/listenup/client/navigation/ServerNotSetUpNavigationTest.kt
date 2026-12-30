package com.calypsan.listenup.client.navigation

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.usecase.auth.SetupUseCase
import com.calypsan.listenup.client.features.connect.OnTelevision
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.features.tv.Remote
import com.calypsan.listenup.client.presentation.auth.SetupViewModel
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.core.SecureStorageUnavailableException
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private const val TELEVISION = "w960dp-h540dp-land-television-xhdpi-notouch-dpad"
private const val PHONE = "w390dp-h844dp-xhdpi"
private const val NOT_SET_UP = "This server isn't set up yet"
private const val FORM = "Create admin account"

/** A server without an administrator: a phone can make one, a television sends for one, and neither strands anybody. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ServerNotSetUpNavigationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** The composable KoinApplication registers a global Koin; a later spec starting its own would fail. */
    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    private val calls = mutableListOf<String>()
    private val auth =
        mock<AuthSession>(MockMode.autoUnit).also { auth ->
            every { auth.authState } calls { MutableStateFlow<AuthState>(AuthState.NeedsSetup) }
            everySuspend { auth.checkServerStatus() } calls {
                calls += "ask"
                AuthState.NeedsSetup
            }
        }
    private val server =
        mock<ServerConfig>(MockMode.autoUnit).also { server ->
            everySuspend { server.disconnectFromServer() } calls { calls += "leave" }
        }

    private fun show(
        type: DeviceType,
        route: @Composable () -> Unit,
    ) {
        composeRule.showForPicture(isDark = false) {
            KoinApplication(
                configuration =
                    koinConfiguration {
                        modules(
                            module {
                                single { server }
                                single { auth }
                                single { DeviceContext(type) }
                                viewModel { SetupViewModel(mock<SetupUseCase>(), auth) }
                            },
                        )
                    },
            ) { if (type == DeviceType.Tv) OnTelevision(route) else route() }
        }
        composeRule.waitForIdle()
    }

    private fun onTv() = show(DeviceType.Tv) { AndroidSetupNavigation(auth) }

    private fun onPhone() = show(DeviceType.Phone) { AndroidSetupNavigation(auth) }

    /** Someone new on a device others already use. */
    @Composable
    private fun Joining() =
        JoinDeviceNavigation(
            signIn = DeviceScreen.SignIn(staying = "Ines"),
            device = "TV",
            isHere = { false },
            onSignedIn = {},
            onBack = { calls += "back" },
        )

    private fun back() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    /** Presses the [keys] of a remote. The picture's frame has a window root of its own, so they go to what is focused. */
    private fun press(vararg keys: String) {
        for (key in keys) {
            composeRule.onNode(isFocused()).performKeyInput { pressKey(Remote.getValue(key)) }
            composeRule.waitForIdle()
        }
    }

    private fun failToLeave() {
        everySuspend { server.disconnectFromServer() } calls { throw SecureStorageUnavailableException("server_url") }
    }

    private fun picture(name: String) {
        System.getenv("LU_SNAPSHOT_DIR")?.ifBlank { null }?.let { composeRule.savePicture(File(it, "$name.png")) }
    }

    private fun text(text: String) = composeRule.onNodeWithText(text)

    @Test
    @Config(qualifiers = TELEVISION)
    fun `a television says where to set the server up, and never asks for an administrator`() {
        onTv()
        text(NOT_SET_UP).assertIsDisplayed()
        text("Set it up in ListenUp on a phone or the web. Then come back here.").assertIsDisplayed()
        text(FORM).assertDoesNotExist()
        picture("android-tv")
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `its focus starts on asking again, with changing server beside that`() {
        onTv()
        text("Try again").assertIsFocused()
        press("OK")
        press("Right")
        text("Change server").assertIsFocused()
        press("OK")
        calls shouldContainExactly ["ask", "leave"]
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `the remote's Back changes server`() {
        onTv()
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `a server that can't be left is said on the television`() {
        failToLeave()
        onTv()
        back()
        text(AuthError.CredentialsUnavailable().message).assertIsDisplayed()
        text(NOT_SET_UP).assertIsDisplayed()
        text("Try again").assertIsFocused()
        picture("android-tv-could-not-leave")
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `somebody joining a television gets the same message, and Back leads to the others`() {
        show(DeviceType.Tv) { Joining() }
        text(NOT_SET_UP).assertIsDisplayed()
        text(FORM).assertDoesNotExist()
        back()
        calls shouldContainExactly ["back"]
        press("Right", "OK")
        calls shouldContainExactly ["back", "leave"]
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone keeps the form, with a way to another server under it`() {
        onPhone()
        text(FORM).assertExists()
        picture("android-phone")
        text("Change server").performScrollTo().performClick()
        composeRule.waitForIdle()
        calls shouldContainExactly ["leave"]
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone's Back leads to the servers too`() {
        onPhone()
        back()
        calls shouldContainExactly ["leave"]
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a server that can't be left is said on the phone, and the form stays`() {
        failToLeave()
        onPhone()
        back()
        text(AuthError.CredentialsUnavailable().message).assertIsDisplayed()
        text(FORM).assertExists()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `somebody joining a phone goes back to the others, and can't change their server`() {
        show(DeviceType.Phone) { Joining() }
        text(FORM).assertExists()
        text("Change server").assertDoesNotExist()
        calls.shouldBeEmpty()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        back()
        calls shouldContainExactly ["back", "back"]
    }
}
