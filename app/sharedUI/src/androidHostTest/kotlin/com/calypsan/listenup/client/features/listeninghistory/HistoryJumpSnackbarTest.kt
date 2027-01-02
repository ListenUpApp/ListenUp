package com.calypsan.listenup.client.features.listeninghistory

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.viewmodel.compose.viewModel
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import com.calypsan.listenup.client.design.components.StandingOffer
import com.calypsan.listenup.client.design.components.StandingOfferArea
import com.calypsan.listenup.client.domain.history.HistoryPlace
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val PLAYING = "Playing from Ch\u00A014 · 0:31"
private val MiniPlayer = 88.dp

/** A jump says where it landed, and offers Undo until the listener takes it, closes it, or it can do nothing more. */
@RunWith(RobolectricTestRunner::class)
class HistoryJumpSnackbarTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = MainScope()
    private val messages = SnackbarHostState()
    private lateinit var standing: StandingOffer
    private val undone = mutableListOf<String>()
    private val closed = mutableListOf<String>()

    @Before
    fun showApp() {
        val _ = composeRule.activityRule.scenario.onActivity { it.setContent { App() } }
    }

    @After
    fun stop() {
        scope.cancel()
    }

    /** The app's two snackbars, over a screen with a mini player. */
    @Composable
    private fun App() {
        standing = viewModel { StandingOffer() }
        MaterialTheme {
            CompositionLocalProvider(
                LocalSnackbarHostState provides messages,
                LocalStandingOffer provides standing,
                LocalNowPlayingInsets provides WindowInsets(bottom = MiniPlayer),
            ) {
                Box(Modifier.fillMaxSize()) {
                    StandingOfferArea(isShellUp = false, isAllowed = true) {}
                    SnackbarHost(messages, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }

    private fun offer(
        name: String = "first",
        place: HistoryPlace? = place(14, "0:31"),
        awaitPlaying: suspend () -> Boolean = { true },
        canUndo: Boolean = true,
        awaitSpent: suspend () -> Unit = { awaitCancellation() },
    ) = composeRule.runOnIdle {
        standing.offerJumpUndo(
            message = place?.let { suspend { "Playing from ${placeMessage(it)}" } },
            messages = messages,
            awaitPlaying = awaitPlaying,
            canUndo = { canUndo },
            awaitSpent = awaitSpent,
            letGo = { closed += name },
        ) { undone += name }
    }

    private fun waitASecond(times: Int = 1) =
        repeat(times) {
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.waitForIdle()
        }

    @Test
    fun `a jump that can't be undone says where it went, and leaves by itself`() {
        offer(canUndo = false)
        composeRule.onNodeWithText(PLAYING).assertIsDisplayed()
        composeRule.onNodeWithText("Undo").assertDoesNotExist()
        waitASecond(times = 10)
        composeRule.onNodeWithText(PLAYING).assertDoesNotExist()
    }

    @Test
    fun `Undo takes the jump back`() {
        offer()
        composeRule.onNodeWithText("Undo").performClick()
        waitASecond()
        composeRule.runOnIdle { undone shouldBe ["first"] }
        composeRule.onNodeWithText(PLAYING).assertDoesNotExist()
    }

    @Test
    fun `closing the app closes the offer, which turning the phone does not`() {
        offer()
        waitASecond()
        composeRule.activityRule.scenario.recreate()
        closed shouldBe []

        composeRule.activityRule.scenario.close()

        closed shouldBe ["first"]
        undone shouldBe []
    }

    @Test
    fun `the offer stands until it is closed, which undoes nothing and is passed on`() {
        offer()
        waitASecond(times = 90)
        composeRule.onNodeWithText(PLAYING).assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Dismiss").performClick()
        waitASecond()
        composeRule.onNodeWithText(PLAYING).assertDoesNotExist()
        composeRule.runOnIdle {
            undone shouldBe []
            closed shouldBe ["first"]
        }
    }

    @Test
    fun `the offer goes once Undo can do nothing more`() {
        val spent = CompletableDeferred<Unit>()
        offer(awaitSpent = { spent.await() })
        composeRule.onNodeWithText(PLAYING).assertIsDisplayed()
        spent.complete(Unit)
        waitASecond()
        composeRule.onNodeWithText(PLAYING).assertDoesNotExist()
        composeRule.runOnIdle { undone shouldBe [] }
    }

    @Test
    fun `nothing is said until the jump plays, nor when it never does`() {
        val plays = CompletableDeferred<Boolean>()
        offer(awaitPlaying = { false })
        offer(awaitPlaying = plays::await)
        composeRule.onNodeWithText(PLAYING).assertDoesNotExist()
        plays.complete(true)
        composeRule.onNodeWithText(PLAYING).assertIsDisplayed()
    }

    @Test
    fun `a second jump takes the first's offer down at once, before it plays`() {
        val plays = CompletableDeferred<Boolean>()
        offer()
        composeRule.onNodeWithText(PLAYING).assertIsDisplayed()

        offer(name = "second", place = place(null, "1:30:30"), awaitPlaying = plays::await)
        waitASecond()
        composeRule.onNodeWithText("Undo").assertDoesNotExist()

        plays.complete(true)
        composeRule.onNodeWithText("Playing from 1:30:30").assertIsDisplayed()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle {
            undone shouldBe ["second"]
            closed shouldBe []
        }
    }

    @Test
    fun `a jump that left no place behind takes the first's offer down, and offers nothing`() {
        offer()
        composeRule.onNodeWithText(PLAYING).assertIsDisplayed()

        offer(name = "second", place = null)
        waitASecond()

        composeRule.onNodeWithText("Undo").assertDoesNotExist()
        composeRule.runOnIdle {
            undone shouldBe []
            closed shouldBe ["second"]
        }
    }

    @Test
    fun `a message is not kept waiting by the offer, which comes back after it`() {
        offer()
        composeRule.onNodeWithText(PLAYING).assertIsDisplayed()

        val _ = scope.launch { messages.showSnackbar("Removed Elantris") }
        composeRule.onNodeWithText("Removed Elantris").assertIsDisplayed()
        composeRule.onNodeWithText(PLAYING).assertDoesNotExist()

        waitASecond(times = 10)
        composeRule.onNodeWithText("Removed Elantris").assertDoesNotExist()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle { undone shouldBe ["first"] }
    }

    @Test
    fun `the offer is still there after the device is turned`() {
        offer()
        composeRule.onNodeWithText(PLAYING).assertIsDisplayed()

        composeRule.activityRule.scenario.recreate()
        showApp()

        composeRule.onNodeWithText("Undo").performClick()
        composeRule.runOnIdle { undone shouldBe ["first"] }
    }

    @Test
    fun `the offer leaves the mini player clear`() {
        offer()
        val appHeight = composeRule.onRoot().getUnclippedBoundsInRoot().height
        composeRule.onNodeWithText("Undo").getUnclippedBoundsInRoot().bottom shouldBeLessThanOrEqualTo appHeight - MiniPlayer
    }
}
