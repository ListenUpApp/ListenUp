package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.home.nextBook
import com.calypsan.listenup.client.features.home.storyAsNext
import com.calypsan.listenup.client.presentation.player.FinishedInfo
import com.calypsan.listenup.client.presentation.player.PartEndedNext
import com.calypsan.listenup.client.presentation.player.PlayerCardAction
import com.calypsan.listenup.client.presentation.player.PlayerOverlay
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.presentation.readingorder.PartStarterEvent
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A story never plays over the listener's place without their saying so. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvStoryStarterTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val events = Channel<PartStarterEvent>(Channel.BUFFERED)

    private val actions =
        noTvActions.run {
            copy(card = { calls += "card $it" }, part = part.copy(playNext = { calls += "next in order" }))
        }

    /** Whether playing a story would lose a place, as the shared starter says. */
    private var losesPlace = true

    /** Whether the shared starter is still looking the place up. */
    private var isLookingUp = false

    private lateinit var stories: TvStoryStarter

    private fun play(
        entryId: String,
        askFirst: Boolean,
    ) {
        if (isLookingUp) return
        if (askFirst && losesPlace) {
            events.trySend(lostPlace(entryId))
        } else {
            calls += "play $entryId"
        }
    }

    private fun show(page: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                RoomTheme {
                    stories = rememberTvStoryStarter(events = events.receiveAsFlow(), play = ::play)
                    page()
                    TvLostPlacePanel(stories)
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** The end of a story, or of a book, with [next] after it. */
    private fun showEnd(
        next: PartEndedNext? = null,
        isBook: Boolean = false,
    ) {
        val state =
            endedCollection().run {
                if (isBook) copy(finished = FinishedInfo(null, null, 163_800_000, null, storyAsNext())) else this
            }
        val part = if (isBook) PlayingPartUiState.WholeBook else PlayingPartUiState.Ended(storyEnded(next = next))
        show {
            TvPlayerScreen(
                state = state,
                part = part,
                progress = { state.twelveMinutesIn() },
                placeLeftMs = null,
                overlay = PlayerOverlay.None,
                actions = actions.startingStoriesWith(stories, player = { state }, part = { part }),
                isCovered = stories.question != null,
            )
        }
    }

    private fun assertAsks(title: String) {
        composeRule.onNodeWithText(title).assertExists()
        composeRule.onNodeWithText("Cancel").assertIsFocused()
        calls.shouldBeEmpty()
    }

    @Test
    fun `it asks with the place that would be lost, and OK keeps it`() {
        show {}
        stories.start("bell", bookTitle = "Low Water")
        composeRule.waitForIdle()
        assertAsks("Play The Ferryman's Bell?")
        composeRule.onNodeWithText("You’re at Ch\u00A031 · 12:40 in Low Water now.").assertExists()
        composeRule.press("OK")
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        calls.shouldBeEmpty()
    }

    @Test
    fun `it plays once they say so`() {
        show {}
        stories.start("bell", bookTitle = "Low Water")
        composeRule.waitForIdle()
        composeRule.press("Up", "OK")
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        calls shouldContainExactly ["play bell"]
    }

    @Test
    fun `Back keeps the place`() {
        show {}
        stories.start("bell", bookTitle = "Low Water")
        composeRule.waitForIdle()
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        calls.shouldBeEmpty()
    }

    @Test
    fun `with no place to lose it plays at once`() {
        losesPlace = false
        show {}
        stories.start("bell", bookTitle = "Low Water")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        calls shouldContainExactly ["play bell"]
    }

    @Test
    fun `a question that comes after they have gone is not asked`() {
        isLookingUp = true
        show {}
        stories.start("bell", bookTitle = "Low Water")
        stories.keepPlace()
        events.trySend(lostPlace("bell"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
    }

    @Test
    fun `a late question about one story is not asked of the next`() {
        isLookingUp = true
        show {}
        stories.start("bell", bookTitle = "Low Water")
        stories.keepPlace()
        stories.start("alibi", bookTitle = "The Salt Road")
        events.trySend(lostPlace("bell"))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        events.trySend(lostPlace("alibi", name = "The Heron's Alibi"))
        composeRule.waitForIdle()
        assertAsks("Play The Heron's Alibi?")
    }

    @Test
    fun `a story after a finished book asks, and keeping the place leads back to its button`() {
        showEnd(isBook = true)
        composeRule.press("OK")
        assertAsks("Play The Ferryman's Bell?")
        composeRule.press("OK")
        composeRule.onNodeWithText("Play next").assertIsFocused()
        calls.shouldBeEmpty()
    }

    @Test
    fun `the next story of a reading order asks when it is in another book`() {
        showEnd(next = nextStory())
        composeRule.press("OK")
        assertAsks("Play The Ferryman's Bell?")
        composeRule.press("Up", "OK")
        calls shouldContainExactly ["play alibi"]
    }

    @Test
    fun `the next story of the same book starts as every other, and the shared starter knows that nothing is lost`() {
        losesPlace = false
        showEnd(next = nextStory().copy(bookId = endedCollection().book.id))
        composeRule.press("OK")
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        calls shouldContainExactly ["play alibi"]
    }

    @Test
    fun `a whole book that is next goes on where it was left`() {
        showEnd(next = nextStory(partName = null))
        composeRule.press("OK")
        calls shouldContainExactly ["next in order"]
    }

    @Test
    fun `a whole book after a finished one goes on where it was left`() {
        val finished = endedCollection().copy(finished = FinishedInfo(null, null, 163_800_000, null, nextBook()))
        show {}
        actions
            .startingStoriesWith(stories, player = { finished }, part = { PlayingPartUiState.WholeBook })
            .card(PlayerCardAction.PlayNextBook)
        calls shouldContainExactly ["card PlayNextBook"]
    }
}
