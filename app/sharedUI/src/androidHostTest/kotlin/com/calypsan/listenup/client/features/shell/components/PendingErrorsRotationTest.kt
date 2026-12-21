package com.calypsan.listenup.client.features.shell.components

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.design.components.CountAsOpenOverlay
import com.calypsan.listenup.client.design.components.OverlayErrorText
import com.calypsan.listenup.client.design.components.rememberOverlayErrors
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rotation recreates the activity. An error the reader has yet to see is still shown on the other side of it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PendingErrorsRotationTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val errors = ErrorBus()
    private var isSheetOpen by mutableStateOf(false)
    private var isSayingSheetOpen by mutableStateOf(false)
    private var isSignedIn by mutableStateOf(true)

    /** One call site for both activities, as an app's own onCreate is. */
    private fun ComponentActivity.show() =
        setContent {
            ListenUpTheme(dynamicColor = false) {
                Box {
                    if (isSheetOpen) CountAsOpenOverlay()
                    if (isSayingSheetOpen) {
                        val sheetErrors = rememberOverlayErrors()
                        CountAsOpenOverlay(sheetErrors)
                        OverlayErrorText(sheetErrors)
                    }
                    if (isSignedIn) AppMessages(remember { SnackbarHostState() }, onReconnect = {}, errorBus = errors)
                }
            }
        }

    private fun timesOnScreen() = composeRule.onAllNodesWithText(OFFLINE).fetchSemanticsNodes().size

    private fun awaitMessage() = composeRule.waitUntil(timeoutMillis = 5_000) { timesOnScreen() == 1 }

    private fun ActivityScenario<ComponentActivity>.rotate() {
        recreate()
        onActivity { it.show() }
        composeRule.waitForIdle()
    }

    private fun launch(test: ActivityScenario<ComponentActivity>.() -> Unit) =
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.show() }
            composeRule.waitForIdle()
            scenario.test()
        }

    @Test
    fun `an error waiting behind a sheet is shown when it closes, though the device turned meanwhile`() =
        launch {
            composeRule.runOnIdle { isSheetOpen = true }
            composeRule.waitForIdle()
            errors.emit(TransportError.NetworkUnavailable())
            composeRule.waitForIdle()

            rotate()
            timesOnScreen() shouldBe 0
            composeRule.runOnIdle { isSheetOpen = false }

            awaitMessage()
        }

    @Test
    fun `an error a sheet has only just said stays the sheet's when the device turns`() =
        launch {
            composeRule.runOnIdle { isSayingSheetOpen = true }
            composeRule.waitForIdle()
            errors.emit(TransportError.NetworkUnavailable())
            awaitMessage()

            rotate()
            awaitMessage()
            composeRule.mainClock.advanceTimeBy(2_000)
            composeRule.runOnIdle { isSayingSheetOpen = false }

            repeat(20) {
                composeRule.mainClock.advanceTimeBy(250)
                composeRule.waitForIdle()
                timesOnScreen() shouldBe 0
            }
        }

    @Test
    fun `an error reported while the screen is being rebuilt is shown`() =
        launch {
            recreate()
            errors.emit(TransportError.NetworkUnavailable())
            onActivity { it.show() }

            awaitMessage()
        }

    @Test
    fun `an error read before the device turned is not shown again`() =
        launch {
            errors.emit(TransportError.NetworkUnavailable())
            awaitMessage()
            composeRule.mainClock.advanceTimeBy(20_000)
            composeRule.waitForIdle()
            timesOnScreen() shouldBe 0

            rotate()

            repeat(20) {
                composeRule.mainClock.advanceTimeBy(250)
                composeRule.waitForIdle()
                timesOnScreen() shouldBe 0
            }
        }

    @Test
    fun `an error left waiting when the reader signs out greets nobody who signs in after`() =
        launch {
            composeRule.runOnIdle { isSheetOpen = true }
            composeRule.waitForIdle()
            errors.emit(TransportError.NetworkUnavailable())
            composeRule.waitForIdle()

            composeRule.runOnIdle { isSignedIn = false }
            composeRule.waitForIdle()
            errors.emit(TransportError.NetworkUnavailable())
            composeRule.runOnIdle {
                isSheetOpen = false
                isSignedIn = true
            }

            repeat(20) {
                composeRule.mainClock.advanceTimeBy(250)
                composeRule.waitForIdle()
                timesOnScreen() shouldBe 0
            }
        }

    private companion object {
        const val OFFLINE = "Can't reach the server. Check your connection."
    }
}
