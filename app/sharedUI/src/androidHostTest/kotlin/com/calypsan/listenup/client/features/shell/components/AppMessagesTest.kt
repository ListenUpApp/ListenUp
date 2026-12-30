package com.calypsan.listenup.client.features.shell.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.features.readingorder.ActionLog
import com.calypsan.listenup.client.features.readingorder.EditorFixtures
import com.calypsan.listenup.client.features.readingorder.ReadingOrderEditor
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.RemovedBookToken
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Errors reach the reader on whichever screen is up. Here a reading order's editor stands for every screen pushed over
 * the shell, where the shell's own messages are not drawn.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h900dp")
class AppMessagesTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val errors = ErrorBus()
    private val snackbars = SnackbarHostState()
    private val events = Channel<ReadingOrderEditorEvent>(Channel.BUFFERED)
    private val offline = TransportError.NetworkUnavailable()
    private val offlineMessage = "Can't reach the server. Check your connection."

    /** As the app draws it: the screen on top of the stack, and the app's messages above every screen. */
    private fun showEditorOnTop() {
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbars,
                    LocalNowPlayingInsets provides WindowInsets(bottom = 0.dp),
                ) {
                    Box {
                        ReadingOrderEditor(
                            state = EditorFixtures.ready(),
                            addBooks = MutableStateFlow(EditorFixtures.addBooks),
                            chooser = PartChooserUiState.Closed,
                            events = events.receiveAsFlow(),
                            partsAdded = emptyFlow(),
                            actions = ActionLog().actions,
                            onBack = {},
                            onGone = {},
                        )
                        AppMessages(
                            snackbarHostState = snackbars,
                            onReconnect = {},
                            modifier = Modifier.align(Alignment.BottomCenter),
                            errorBus = errors,
                        )
                    }
                }
            }
        }
    }

    private fun awaitText(text: String) =
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }

    @Test
    fun `an error on a screen pushed over the shell is shown there`() {
        showEditorOnTop()

        errors.emit(offline)

        awaitText(offlineMessage)
    }

    @Test
    fun `an error while the list of books is open is said in the list, and not again once it closes`() {
        showEditorOnTop()
        composeRule.onNodeWithText("Add books").performClick()
        composeRule.onNode(isHeading() and hasText("Add books")).assertExists()

        errors.emit(offline)
        awaitText(offlineMessage)
        snackbars.currentSnackbarData.shouldBeNull()
        composeRule.onNode(isHeading() and hasText("Add books")).assertExists()
        composeRule.mainClock.advanceTimeBy(2_000) // Time to read it.

        composeRule.onNodeWithText("Cancel").performClick()
        repeat(20) {
            composeRule.mainClock.advanceTimeBy(250)
            composeRule.waitForIdle()
            snackbars.currentSnackbarData.shouldBeNull()
        }
    }

    @Test
    fun `a removal waits for an error to be read rather than taking it down`() {
        showEditorOnTop()
        errors.emit(offline)
        awaitText(offlineMessage)

        val _ = events.trySend(ReadingOrderEditorEvent.Removed("Elantris", RemovedBookToken()))
        composeRule.waitForIdle()
        snackbars.currentSnackbarData
            .shouldNotBeNull()
            .visuals.message shouldBe offlineMessage

        composeRule.runOnIdle { snackbars.currentSnackbarData?.dismiss() }
        awaitText("Removed Elantris")
    }
}
