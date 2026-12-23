package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    @Test
    fun `Undo takes the jump back`() {
        showHost()
        scope.launch { snackbars.offerJumpUndo(place(14, "0:31"), awaitPlaying = { true }) { undone += "first" } }
        composeRule.onNodeWithText("Playing from Ch 14 · 0:31").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle { undone shouldBe ["first"] }
    }

    @Test
    fun `nothing is said until the jump plays, nor when it never does`() {
        val plays = CompletableDeferred<Boolean>()
        showHost()
        scope.launch { snackbars.offerJumpUndo(place(14, "0:31"), awaitPlaying = { false }) {} }
        scope.launch { snackbars.offerJumpUndo(place(null, "1:30:30"), awaitPlaying = plays::await) {} }
        composeRule.onNodeWithText("Playing from", substring = true).assertDoesNotExist()
        plays.complete(true)
        composeRule.onNodeWithText("Playing from 1:30:30").assertIsDisplayed()
    }

    @Test
    fun `a second jump's offer replaces the first's, and undoes the second alone`() {
        showHost()
        scope.launch { snackbars.offerJumpUndo(place(14, "0:31"), awaitPlaying = { true }) { undone += "first" } }
        composeRule.waitForIdle()
        scope.launch { snackbars.offerJumpUndo(place(null, "1:30:30"), awaitPlaying = { true }) { undone += "second" } }
        composeRule.onNodeWithText("Playing from 1:30:30").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle { undone shouldBe ["second"] }
    }
}
