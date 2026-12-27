package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.home.nextBook
import com.calypsan.listenup.client.features.nowplaying.NO_COVER
import com.calypsan.listenup.client.features.nowplaying.chapteredState
import com.calypsan.listenup.client.features.nowplaying.loadedPlayerState
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.client.presentation.player.FinishedInfo
import com.calypsan.listenup.client.presentation.player.PlayerOverlay
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MINUTE = 60_000L

/** The player, worked with nothing but a remote's keys. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvPlayerScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private var overlay by mutableStateOf<PlayerOverlay>(PlayerOverlay.None)
    private var state by mutableStateOf(chapteredState())
    private var placeLeft by mutableStateOf<Long?>(null)

    /** Eight minutes into chapter 6, which is 20:35 long. */
    private fun progressOf(state: PlayerUiState.Loaded) =
        PlayerProgress(
            chapterPositionMs = 8 * MINUTE,
            chapterDurationMs = state.chapter.durationMs,
            bookPositionMs = state.chapter.startMs + 8 * MINUTE,
            bookDurationMs = state.book.durationMs,
        )

    private fun show(first: PlayerUiState.Loaded = chapteredState()) {
        state = first
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                RoomTheme {
                    TvPlayerScreen(state, { progressOf(state) }, placeLeft, overlay, actions())
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun actions() =
        TvPlayerActions(
            playPause = { calls += "play or pause" },
            skipBack = { calls += "back" },
            skipForward = { calls += "forward" },
            seekTo = { calls += "seek ${(it - state.chapter.startMs) / 1_000}" },
            previousChapter = { calls += "previous" },
            nextChapter = { calls += "next" },
            chapter = { calls += "chapter $it" },
            returnToPlaceLeft = {
                calls += "return"
                placeLeft = null
            },
            speed = { calls += "speed $it" },
            stepSpeed = { calls += if (it) "faster" else "slower" },
            sleep =
                SleepActions(
                    set = { calls += "sleep $it" },
                    extend = { calls += "extend $it" },
                    cancel = { calls += "no sleep" },
                ),
            open = { overlay = it },
            closePanel = { overlay = PlayerOverlay.None },
            book = { calls += "book" },
            retry = { calls += "retry" },
            card = { calls += "card $it" },
            rate = { calls += "rate $it" },
            close = { calls += "close" },
            home = { calls += "home" },
        )

    private fun press(vararg keys: String) = composeRule.press(*keys)

    private fun focused(matcher: SemanticsMatcher) = composeRule.onNode(isFocused() and matcher).assertExists()

    private fun hold(
        key: String,
        forMs: Long,
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.onNode(isRoot()).performKeyInput { keyDown(Remote.getValue(key)) }
        composeRule.mainClock.advanceTimeBy(forMs)
        composeRule.onNode(isRoot()).performKeyInput { keyUp(Remote.getValue(key)) }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
    }

    @Test
    fun `OK pauses, Left and Right skip, and the focus never leaves the button`() {
        show()
        focused(hasContentDescription("Pause"))
        press("OK", "Left", "Right", "Right")
        calls shouldContainExactly ["play or pause", "back", "forward", "forward"]
        focused(hasContentDescription("Pause"))
    }

    @Test
    fun `holding Right runs ahead, and lands once`() {
        show()
        hold("Right", forMs = 1_400)
        // The press itself, then four times 30 seconds on from 8:00.
        calls shouldContainExactly ["forward", "seek 600"]
    }

    @Test
    fun `Up is the book's page and Back leaves`() {
        show()
        press("Up")
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        calls shouldContainExactly ["book", "close"]
    }

    @Test
    fun `after a long skip the way back is offered, and hands the focus on when used`() {
        show()
        placeLeft = state.chapter.startMs + 2 * MINUTE
        composeRule.waitForIdle()
        press("Down")
        focused(hasText("Back to where I was"))
        press("OK")
        calls shouldContainExactly ["return"]
        focused(hasContentDescription("Pause"))
    }

    @Test
    fun `chapters open on the one being played, and OK plays another`() {
        show()
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()
        composeRule.onNodeWithText("6 of 75").assertExists()
        focused(hasContentDescription("Bridge Four", substring = true))
        press("Down", "OK")
        calls shouldContainExactly ["chapter 6"]
        overlay shouldBe PlayerOverlay.None
        focused(hasContentDescription("Pause"))
    }

    @Test
    fun `a chapter without a number has neither a place among the chapters nor a counter, only its name`() {
        val playing = chapteredState()
        val part = "Part One: The Harbour"
        show(
            playing.copy(
                chapter = playing.chapter.copy(number = null, title = part),
                chapters = playing.chapters.map { if (it.isCurrent) it.copy(number = null, title = part) else it },
            ),
        )
        composeRule.onNodeWithText(part, substring = true).assertExists()
        composeRule.onNodeWithText("of 75", substring = true).assertDoesNotExist()

        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()

        composeRule.onNodeWithText("of 75", substring = true).assertDoesNotExist()
        focused(hasContentDescription("$part, now playing", substring = true))
    }

    @Test
    fun `the player's list says the phone's total, and a part's own track is one stop without a number`() {
        val playing = chapteredState()
        val part = "Part Two: The Crossing"
        val next = playing.chapter.index + 1
        show(
            playing.copy(
                chapter = playing.chapter.copy(total = 74),
                chapters = playing.chapters.map { if (it.index == next) it.copy(number = null, title = part) else it },
            ),
        )
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()

        composeRule.onNodeWithText("6 of 74").assertExists()
        press("Down")
        focused(hasContentDescription("Play from $part, ", substring = true))
        press("OK")
        calls shouldContainExactly ["chapter $next"]
    }

    @Test
    fun `Left closes the chapters with nothing changed`() {
        show()
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()
        press("Down", "Down", "Left")
        overlay shouldBe PlayerOverlay.None
        calls shouldContainExactly []
        focused(hasText("Chapters"))
    }

    @Test
    fun `the speeds open on the one in use, and stay open`() {
        show()
        overlay = PlayerOverlay.SpeedPicker
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1.0×").assertIsFocused().assertIsSelected()
        press("Down", "OK", "Left", "OK")
        calls shouldContainExactly ["speed 1.75", "speed 1.5"]
        overlay shouldBe PlayerOverlay.SpeedPicker
        press("Left", "Left")
        overlay shouldBe PlayerOverlay.None
    }

    @Test
    fun `the sleep timer offers the end of the chapter first`() {
        show()
        overlay = PlayerOverlay.SleepTimer
        composeRule.waitForIdle()
        composeRule.onNodeWithText("End of chapter, 12 min").assertIsFocused()
        press("OK")
        calls shouldContainExactly ["sleep ${SleepTimerMode.EndOfChapter}"]
        overlay shouldBe PlayerOverlay.None
    }

    @Test
    fun `a book without chapters has nothing about chapters`() {
        show(loadedPlayerState(coverPath = NO_COVER, isWholeBook = true))
        composeRule.onNodeWithText("Whole book").assertExists()
        composeRule.onNodeWithText("Chapters").assertDoesNotExist()
        overlay = PlayerOverlay.SleepTimer
        composeRule.waitForIdle()
        composeRule.onNodeWithText("15 min").assertIsFocused()
    }

    @Test
    fun `while the timer runs it adds time or cancels`() {
        show(chapteredState().copy(sleepTimer = timer(leftMs = 21 * MINUTE + 1)))
        composeRule.onNodeWithText("22 min").assertExists()
        overlay = PlayerOverlay.SleepTimer
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pauses in 22 min").assertExists()
        press("Right", "OK", "Down", "OK")
        calls shouldContainExactly ["extend 10", "no sleep"]
    }

    @Test
    fun `in the timer's last minute keep listening has the focus`() {
        show(chapteredState().copy(sleepTimer = timer(leftMs = 50_000)))
        composeRule.onNodeWithText("Keep listening").assertIsFocused()
        press("OK")
        calls shouldContainExactly ["no sleep"]
    }

    @Test
    fun `once the timer has paused the book, the focus is on play`() {
        show(chapteredState().copy(sleepTimer = timer(leftMs = 50_000)))
        state = chapteredState(phase = PlayerPhase.Paused, primary = PrimaryControl.Play)
        composeRule.waitForIdle()
        focused(hasContentDescription("Play"))
        press("OK")
        calls shouldContainExactly ["play or pause"]
    }

    @Test
    fun `the end of the chapter is as far off here as it is on the player`() {
        show(chapteredState().copy(sleepTimer = timer(leftMs = 12 * MINUTE + 1, mode = SleepTimerMode.EndOfChapter)))
        composeRule.onNodeWithText("12 min").assertExists()
    }

    @Test
    fun `left alone the controls step back, and keys still do their job`() {
        show()
        press("Down")
        composeRule.mainClock.advanceTimeBy(12_000)
        composeRule.waitForIdle()
        press("OK")
        calls shouldContainExactly ["play or pause"]
        composeRule.mainClock.advanceTimeBy(12_000)
        composeRule.waitForIdle()
        // Up only brings them back; the next one is the book's page.
        press("Up")
        calls shouldContainExactly ["play or pause"]
        press("Up")
        calls shouldContainExactly ["play or pause", "book"]
    }

    @Test
    fun `without the connection it says it is trying`() {
        show(chapteredState(phase = PlayerPhase.Reconnecting, primary = PrimaryControl.Busy))
        composeRule.onNodeWithText("Reconnecting…").assertExists()
        press("OK", "Right", "OK")
        calls shouldContainExactly ["retry", "home"]
    }

    @Test
    fun `a file it can't play offers another book first, in words for a television`() {
        show(
            chapteredState(
                phase = PlayerPhase.Failed(PlaybackError.UnsupportedFormat()),
                primary = PrimaryControl.Retry,
            ),
        )
        composeRule.onNodeWithText("This TV can't play the kind of file it is.", substring = true).assertExists()
        composeRule.onNodeWithText("Choose another book").assertIsFocused()
    }

    @Test
    fun `at the end OK plays the next book, and the stars are above`() {
        show(finished(next = true))
        composeRule.onNodeWithText("Play next book").assertIsFocused()
        press("Up", "Right", "Right", "Right", "Left", "OK")
        calls shouldContainExactly ["rate 2"]
    }

    @Test
    fun `with nothing next the stars come first`() {
        show(finished(next = false))
        press("Right", "OK", "Down", "OK")
        calls shouldContainExactly ["rate 1", "card ListenAgain"]
    }

    private fun timer(
        leftMs: Long,
        mode: SleepTimerMode = SleepTimerMode.Duration(30),
    ) = SleepTimerState.Active(
        mode = mode,
        remainingMs = leftMs,
        totalMs = 30 * MINUTE,
        startedAt = 0,
    )

    private fun finished(next: Boolean) =
        chapteredState(phase = PlayerPhase.Finished, primary = PrimaryControl.ListenAgain).copy(
            finished =
                FinishedInfo(
                    finishedAtMs = null,
                    startedAtMs = null,
                    durationMs = 163_800_000,
                    yourHalfStars = null,
                    nextBook = if (next) nextBook() else null,
                ),
        )
}
