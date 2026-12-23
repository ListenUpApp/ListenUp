package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.history.HistoryPlace
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A jump says where it landed, and Undo takes that jump back. */
@RunWith(RobolectricTestRunner::class)
class HistoryJumpSnackbarTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val snackbars = SnackbarHostState()
    private lateinit var scope: CoroutineScope
    private val undone = mutableListOf<String>()

    private fun showHost() =
        composeRule.setContent {
            scope = rememberCoroutineScope()
            MaterialTheme { SnackbarHost(snackbars) }
        }

    private fun offer(
        place: HistoryPlace,
        awaitPlaying: suspend () -> Boolean = { true },
        canUndo: Boolean = true,
        undo: () -> Unit = {},
    ) = scope.launch { snackbars.offerJumpUndo(place, awaitPlaying, canUndo = { canUndo }, undo) }

    @Test
    fun `a jump that can't be undone says where it went, and no more`() {
        showHost()
        offer(place(14, "0:31"), canUndo = false)
        composeRule.onNodeWithText("Playing from Ch 14 · 0:31").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test
    fun `Undo takes the jump back`() {
        showHost()
        offer(place(14, "0:31")) { undone += "first" }
        composeRule.onNodeWithText("Playing from Ch 14 · 0:31").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle { undone shouldBe ["first"] }
    }

    @Test
    fun `nothing is said until the jump plays, nor when it never does`() {
        val plays = CompletableDeferred<Boolean>()
        showHost()
        offer(place(14, "0:31"), awaitPlaying = { false }) {}
        offer(place(null, "1:30:30"), awaitPlaying = plays::await) {}
        composeRule.onNodeWithText("Playing from", substring = true).assertDoesNotExist()
        plays.complete(true)
        composeRule.onNodeWithText("Playing from 1:30:30").assertIsDisplayed()
    }

    @Test
    fun `a second jump's offer replaces the first's, and undoes the second alone`() {
        showHost()
        offer(place(14, "0:31")) { undone += "first" }
        composeRule.waitForIdle()
        offer(place(null, "1:30:30")) { undone += "second" }
        composeRule.onNodeWithText("Playing from 1:30:30").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle { undone shouldBe ["second"] }
    }
}
