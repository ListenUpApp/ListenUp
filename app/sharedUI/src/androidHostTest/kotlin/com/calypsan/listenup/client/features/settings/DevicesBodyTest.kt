package com.calypsan.listenup.client.features.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.design.components.LocalAskServerAgain
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.features.settings.search.ThreeDevices
import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.client.testing.UnderStatusBar
import com.calypsan.listenup.client.testing.Windows
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Devices page under a status bar, and when it can't be loaded. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Windows.PHONE)
class DevicesBodyTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var backs = 0
    private var retries = 0
    private var heroColor = Color.Unspecified

    /** Fifteen devices, which is more than a phone shows. */
    private val manyDevices =
        DevicesUiState.Ready(
            ThreeDevices.devices +
                List(12) { ThreeDevices.devices.last().copy(sessionId = "more-$it") },
        )

    @Composable
    private fun Page(
        state: DevicesUiState,
        isWide: Boolean = false,
    ) = UnderStatusBar(StatusBar) {
        MaterialTheme {
            heroColor = MaterialTheme.colorScheme.primaryContainer
            DevicesBody(
                state = state,
                isWide = isWide,
                onBack = { backs++ },
                onRevokeDevice = {},
                onSignOutOthers = {},
                onRetry = { retries++ },
            )
        }
    }

    @Test
    fun `on a phone the status bar's band keeps the hero's colour while the devices scroll under it`() {
        composeRule.setContent { Page(manyDevices) }
        composeRule.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Devices").assertDoesNotExist()

        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        val band =
            (0 until with(composeRule.density) { StatusBar.roundToPx() })
                .flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y] } }
                .toSet()

        band shouldBe setOf(heroColor)
    }

    @Test
    fun `a device can be signed in from above the others, and an old server says why not`() {
        var typed = 0
        var server by mutableStateOf<FeatureAvailability>(FeatureAvailability.Available)
        composeRule.setContent {
            CompositionLocalProvider(LocalAskServerAgain provides {}) {
                MaterialTheme {
                    DevicesBody(
                        state = ThreeDevices,
                        isWide = false,
                        onBack = {},
                        onRevokeDevice = {},
                        onSignOutOthers = {},
                        onRetry = {},
                        signInAvailability = server,
                        onSignInDevice = { typed++ },
                    )
                }
            }
        }
        composeRule.onNodeWithText("Sign in a device").performClick()
        typed shouldBe 1
        composeRule.onNodeWithText("Other devices").getUnclippedBoundsInRoot().top shouldBeGreaterThanOrEqualTo
            composeRule.onNodeWithText("Sign in a device").getUnclippedBoundsInRoot().bottom

        server = FeatureAvailability.NeedsNewerServer(neededVersion = "0.9.50", serverVersion = "0.9.1", isAdmin = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sign in a device").performClick()
        typed shouldBe 1
        composeRule.onNodeWithText("Signing in a device needs a newer server").assertIsDisplayed()
        composeRule.onNodeWithText("Update ListenUp on the server to sign in devices.").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `on a tablet the whole page starts under the status bar`() {
        composeRule.setContent { Page(manyDevices, isWide = true) }

        val back = composeRule.onNodeWithContentDescription("Back").getUnclippedBoundsInRoot()

        // The bar, the page's margin and the hero's own padding.
        back.top shouldBeGreaterThanOrEqualTo StatusBar + 40.dp
    }

    @Test
    fun `when the devices can't be loaded there is still a way back, and another try`() {
        composeRule.setContent { Page(DevicesUiState.Error(TransportError.NetworkUnavailable())) }

        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Try again").performClick()

        backs shouldBe 1
        retries shouldBe 1
    }

    private companion object {
        val StatusBar = 32.dp
    }
}
