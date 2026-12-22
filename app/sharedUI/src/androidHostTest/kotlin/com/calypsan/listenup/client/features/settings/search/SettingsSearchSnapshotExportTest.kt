package com.calypsan.listenup.client.features.settings.search

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.client.testing.UnderStatusBar
import com.calypsan.listenup.client.design.components.LandingHost
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.features.settings.DevicesBody
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.client.testing.AtFontScale
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders Search in Settings to PNGs, so it can be looked at. Off unless LU_SNAPSHOT_DIR names a directory, so it never
 * runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-xhdpi")
@RunWith(RobolectricTestRunner::class)
class SettingsSearchSnapshotExportTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    private val manyDevices =
        ThreeDevices.copy(devices = ThreeDevices.devices + List(12) { ThreeDevices.devices.last().copy(sessionId = "$it") })

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export Search in Settings", !dir.isNullOrBlank())
    }

    @Test
    fun idle() = export("1-idle")

    @Test
    fun idleDark() = export("1-idle-dark", isDark = true)

    @Test
    fun typing() = export("2-typing-sle", words = "sle")

    @Test
    fun typingDark() = export("2-typing-sle-dark", isDark = true, words = "sle")

    @Test
    fun synonym() = export("3-dark-mode", words = "dark mode")

    @Test
    fun nothing() = export("4-no-results", words = "podcast")

    @Test
    fun waiting() = export("4-waiting-for-hardcover", words = "hardcover", hardcoverAnswers = false)

    @Test
    fun deeper() = export("5-sign-out", words = "sign out")

    @Test
    fun admin() = export("7-regis-admin", words = "regis")

    @Test
    fun landed() = export("6-landed-bedtime", words = "bedtime", choose = "Bedtime")

    @Test
    fun landedDark() = export("6-landed-bedtime-dark", isDark = true, words = "bedtime", choose = "Bedtime")

    @Test
    @Config(qualifiers = "w1280dp-h900dp-mdpi")
    fun wide() = export("8-wide-sle", words = "sle")

    @Test
    @Config(qualifiers = "w1280dp-h900dp-mdpi")
    fun wideIdle() = export("8-wide-idle")

    @Test
    @Config(qualifiers = "w1280dp-h900dp-mdpi")
    fun wideNothing() = export("8-wide-no-results", words = "podcast")

    @Test
    @Config(qualifiers = "w1280dp-h900dp-mdpi")
    fun wideLanded() = export("8-wide-landed-bedtime", words = "bedtime", choose = "Bedtime")

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun phoneOnItsSide() = export("8-phone-on-its-side-sle", words = "sle")

    @Test
    fun largeText() = export("9-large-text-sle", fontScale = 2f, words = "sle")

    @Test
    fun largeTextIdle() = export("9-large-text-idle", fontScale = 2f)

    @Test
    fun landedOnDevices() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Themed(isDark = false) {
                LandingHost(landing = SettingLanding.on(SettingId.SIGN_OUT_OTHER_DEVICES), isLoaded = true) {
                    DevicesBody(
                        state = ThreeDevices,
                        isWide = false,
                        onBack = {},
                        onRevokeDevice = {},
                        onSignOutOthers = {},
                        onRetry = {},
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(WHILE_LIT_MS)
        save("6-landed-devices")
    }

    @Test
    fun devicesScrolled() = exportDevices("10-devices-scrolled", manyDevices, isScrolled = true)

    @Test
    @Config(qualifiers = "w1280dp-h900dp-mdpi")
    fun devicesWide() = exportDevices("10-devices-wide", manyDevices, isWide = true, isScrolled = true)

    @Test
    fun devicesFailed() = exportDevices("10-devices-failed", DevicesUiState.Error(TransportError.NetworkUnavailable()))

    private fun exportDevices(
        name: String,
        state: DevicesUiState,
        isWide: Boolean = false,
        isScrolled: Boolean = false,
    ) {
        composeRule.setContent {
            UnderStatusBar(height = 32.dp) {
                Themed(isDark = false) {
                    DevicesBody(
                        state = state,
                        isWide = isWide,
                        onBack = {},
                        onRevokeDevice = {},
                        onSignOutOthers = {},
                        onRetry = {},
                    )
                }
            }
        }
        if (isScrolled) composeRule.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        composeRule.waitForIdle()
        save(name)
    }

    private fun export(
        name: String,
        isDark: Boolean = false,
        fontScale: Float = 1f,
        words: String? = null,
        choose: String? = null,
        hardcoverAnswers: Boolean = true,
    ) {
        val search = searchViewModel(isAdmin = hardcoverAnswers, hardcoverAnswers = hardcoverAnswers)
        composeRule.setContent {
            AtFontScale(fontScale) {
                Themed(isDark) { SettingsPage(search = search, calls = SettingsCalls()) }
            }
        }
        if (words != null) {
            composeRule.onNodeWithText("Search settings").performClick()
            composeRule.onNode(hasSetTextAction()).performTextInput(words)
            composeRule.waitForIdle()
        }
        if (choose != null) {
            composeRule.mainClock.autoAdvance = false
            composeRule.onNode(hasText(choose) and hasClickAction()).performClick()
            composeRule.mainClock.advanceTimeBy(WHILE_LIT_MS)
        }
        save(name)
    }

    @Composable
    private fun Themed(
        isDark: Boolean,
        content: @Composable () -> Unit,
    ) = ListenUpTheme(darkTheme = isDark, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surface, content = content)
    }

    private fun save(name: String) {
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        /** Past the scroll and the fade in, before the fade out. */
        const val WHILE_LIT_MS = 800L
    }
}
