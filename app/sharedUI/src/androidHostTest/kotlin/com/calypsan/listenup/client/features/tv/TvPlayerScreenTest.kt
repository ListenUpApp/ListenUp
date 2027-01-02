package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.home.nextBook
import com.calypsan.listenup.client.features.home.storyAsNext
import com.calypsan.listenup.client.features.nowplaying.NO_COVER
import com.calypsan.listenup.client.features.nowplaying.PartActions
import com.calypsan.listenup.client.features.nowplaying.bookChapterRows
import com.calypsan.listenup.client.features.nowplaying.chapteredState
import com.calypsan.listenup.client.features.nowplaying.loadedPlayerState
import com.calypsan.listenup.client.features.nowplaying.omnibusChapters
import com.calypsan.listenup.client.features.nowplaying.playerRows
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.client.presentation.player.FinishedInfo
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartLeft
import com.calypsan.listenup.client.presentation.player.PlayerOverlay
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.core.BookId
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val MINUTE = 60_000L
private const val MOST_BUTTONS = 5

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
    private var part by mutableStateOf<PlayingPartUiState>(PlayingPartUiState.WholeBook)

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
                    TvPlayerScreen(state, part, { progressOf(state) }, placeLeft, overlay, actions())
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
            part =
                PartActions(
                    goToChapter = {},
                    returnToIt = {
                        calls += "return to the story"
                        part = PlayingPartUiState.Playing(story())
                    },
                    playNext = { calls += "next in order" },
                    keepPlayingTheBook = { calls += "keep playing" },
                    listenAgain = { calls += "story again" },
                    markBookFinished = {
                        calls += "mark"
                        showBookAs(PartEndedBook.MarkedFinished)
                    },
                    undoMarkBookFinished = {
                        calls += "undo"
                        showBookAs(PartEndedBook.MarkFinished)
                    },
                ),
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
    fun `the chapters are under their books and parts, and the side says which one plays`() {
        val playing = chapteredState()
        show(
            playing.copy(
                chapter = playing.chapter.copy(index = 1, number = 2, total = 3, title = "Falling Star"),
                chapters = playerRows(omnibusChapters, current = 1),
            ),
        )
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()

        // Once beside the list, once in it.
        composeRule.onAllNodesWithText("The War of the Worlds").assertCountEquals(2)
        composeRule.onNodeWithText("2 of 3").assertExists()
        composeRule.onNode(hasContentDescription("Part One, 2 chapters, 20 minutes")).assertExists()
        press("Down")
        focused(hasContentDescription("Play from Part Two, 1 chapter, 20 minutes"))
        press("Down", "Down")
        focused(hasContentDescription("Introduction", substring = true))
    }

    @Test
    fun `a new book leaves the last one's part behind`() {
        val rows = playerRows(omnibusChapters, current = 4)
        rows.headingsAround(1) shouldBe ["The War of the Worlds", "Part One"]
        rows.headingsAround(3) shouldBe ["The War of the Worlds", "Part Two"]
        rows.headingsAround(4) shouldBe ["The Time Machine"]
        bookChapterRows(5).headingsAround(5) shouldBe []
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
        calls shouldContainExactly ["rate 3"]
    }

    @Test
    fun `at the end of a book the next may be a story, named with the book it is from and no number`() {
        show(finished(next = true).run { copy(finished = finished?.copy(nextBook = storyAsNext())) })
        composeRule.onNodeWithText("Next in Ultimate Read Order").assertExists()
        composeRule.onNodeWithText("The Ferryman's Bell").assertExists()
        composeRule.onNodeWithText("from Low Water", substring = true).assertExists()
        composeRule.onNodeWithText("Book 2", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Play next").assertIsFocused()
        press("OK")
        calls shouldContainExactly ["card PlayNextBook"]
    }

    @Test
    fun `with nothing next the stars come first`() {
        show(finished(next = false))
        press("Right", "OK", "Down", "OK")
        calls shouldContainExactly ["rate 2", "card ListenAgain"]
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

    private fun showStory(
        name: String = "The Ferryman's Bell",
        first: PlayerUiState.Loaded = collection(),
    ) {
        part = PlayingPartUiState.Playing(story(name), canComeBack = true)
        show(first)
    }

    private fun showBookAs(book: PartEndedBook) {
        part = PlayingPartUiState.Ended(checkNotNull(part.ending).copy(book = book))
    }

    private fun showEnd(ended: PartEnded) {
        part = PlayingPartUiState.Ended(ended)
        show(endedCollection())
    }

    @Test
    fun `a story goes by its own name, and says what is left of it`() {
        showStory()
        composeRule.onNodeWithText("The Ferryman's Bell").assertExists()
        composeRule.onNodeWithText("from Low Water and Other Stories").assertExists()
        composeRule.onNodeWithText("Odile Fenwick").assertDoesNotExist()
        // Three chapters and 22 minutes of this one.
        composeRule.onNodeWithText("1h 52m left in this part").assertExists()
        composeRule.onNode(hasContentDescription("1 hour 52 minutes left in this part")).assertExists()
        composeRule.onNodeWithText("Chapter 11", substring = true).assertExists()
        composeRule.onNodeWithText("of 24", substring = true).assertDoesNotExist()
        focused(
            hasContentDescription(
                "Pause. The Ferryman's Bell, from Low Water and Other Stories. " +
                    "Chapter 11, The Far Bank, 22 minutes left in chapter.",
            ),
        )
    }

    @Test
    fun `a story called the same as its book says it is a part of it`() {
        showStory(first = collection(title = "The Ferryman's Bell"))
        composeRule.onNodeWithText("Part of the book").assertExists()
    }

    @Test
    fun `the book's last chapter still leads to the end of a story`() {
        val last = collection(current = 23)
        part = PlayingPartUiState.Playing(story(last = 23))
        show(last)
        press("Down", "Left")
        focused(hasContentDescription("End of this part"))
        press("OK")
        calls shouldContainExactly ["next"]
    }

    @Test
    fun `before its last chapter a story goes on to the next one`() {
        showStory()
        composeRule.onNode(hasContentDescription("Next chapter")).assertExists()
        composeRule.onNode(hasContentDescription("End of this part")).assertDoesNotExist()
    }

    @Test
    fun `at the end of a story OK plays what is next in the order`() {
        showEnd(storyEnded())
        composeRule.onNodeWithText("Next in Saltmarsh, in story order").assertExists()
        composeRule.onNodeWithText("from Low Water and Other Stories · 4 of 7 · 1h 12m").assertExists()
        composeRule
            .onNode(
                hasContentDescription(
                    "You finished The Ferryman's Bell. Next in Saltmarsh, in story order: The Heron's Alibi, 4 of 7.",
                ),
            ).assertExists()
        composeRule.onNodeWithText("Play next").assertIsFocused()
        press("OK", "Right", "OK", "Right", "OK")
        calls shouldContainExactly ["next in order", "keep playing", "home"]
    }

    @Test
    fun `until it is known what follows a story, the book isn't called finished`() {
        part = PlayingPartUiState.Playing(story())
        show(finished(next = true).run { copy(book = endedCollection().book) })
        composeRule.onNodeWithText("You finished", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Play next book").assertDoesNotExist()
    }

    @Test
    fun `what follows a story may take a while, and that is said, but a moment isn't mentioned`() {
        composeRule.mainClock.autoAdvance = false
        part = PlayingPartUiState.Playing(story())
        show(endedCollection())
        val loading = composeRule.onNodeWithContentDescription("Loading")
        composeRule.mainClock.advanceTimeBy(300)
        loading.assertDoesNotExist()
        composeRule.mainClock.advanceTimeBy(1_000)
        loading.assertExists()

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        calls shouldContainExactly ["close"]

        composeRule.mainClock.autoAdvance = true
        part = PlayingPartUiState.Ended(storyEnded())
        composeRule.waitForIdle()
        loading.assertDoesNotExist()
        focused(hasText("Play next", substring = true))
    }

    @Test
    fun `after an order's last story it can be heard again`() {
        showEnd(storyEnded(next = null, completedOrder = "Saltmarsh, in story order"))
        composeRule.onNodeWithText("That was the last one in Saltmarsh, in story order.").assertExists()
        composeRule.onNodeWithText("Keep playing the book").assertIsFocused()
        press("Right", "OK")
        calls shouldContainExactly ["story again"]
    }

    @Test
    fun `where only the book's end follows, nothing offers to play on`() {
        showEnd(storyEnded(next = null, book = PartEndedBook.Over))
        composeRule.onNodeWithText("Keep playing the book").assertDoesNotExist()
        composeRule.onNodeWithText("Listen again").assertIsFocused()
        press("Up", "Down", "OK")
        calls shouldContainExactly ["story again"]
    }

    @Test
    fun `with every story heard the book can be finished and that taken back, on the same button`() {
        showEnd(storyEnded(book = PartEndedBook.MarkFinished))
        composeRule.onNodeWithText("You've heard every part of this book.").assertExists()
        composeRule.onNodeWithText("Play next").assertIsFocused()
        press("Right", "OK")
        composeRule.onNodeWithText("The book is marked as finished.").assertExists()
        composeRule.onNodeWithText("Undo").assertIsFocused()
        press("OK")
        composeRule.onNodeWithText("Mark the book as finished").assertIsFocused()
        calls shouldContainExactly ["mark", "undo"]
    }

    @Test
    fun `a sleep timer that ended with the story says so`() {
        showEnd(storyEnded(isTimerUp = true))
        composeRule.onNodeWithText("Your sleep timer stopped here.").assertExists()
        composeRule.onNodeWithText("Play next").assertIsFocused()
    }

    @Test
    fun `Back leaves the end of a story`() {
        showEnd(storyEnded())
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        calls shouldContainExactly ["close"]
    }

    /** Opens the panel behind [button] with the remote, lets everything end meanwhile, and closes it. */
    private fun endsUnder(
        button: String,
        ended: () -> Unit,
    ) {
        press("Down")
        repeat(MOST_BUTTONS) { press("Left") }
        repeat(MOST_BUTTONS) { if (!isFocused(button)) press("Right") }
        press("OK")
        overlay shouldNotBe PlayerOverlay.None
        ended()
        composeRule.waitForIdle()
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
        overlay shouldBe PlayerOverlay.None
        calls.clear()
    }

    private fun isFocused(button: String) = composeRule.onAllNodes(isFocused() and hasText(button)).fetchSemanticsNodes().isNotEmpty()

    private fun storyEndsUnder(panel: String) {
        showStory()
        endsUnder(panel) {
            part = PlayingPartUiState.Ended(storyEnded())
            state = endedCollection()
        }
        composeRule.onNodeWithText("Play next").assertIsFocused()
        press("OK")
        calls shouldContainExactly ["next in order"]
    }

    @Test
    fun `a story that ends under the chapters has the focus once they close`() = storyEndsUnder("Chapters")

    @Test
    fun `a story that ends under the speeds has the focus once they close`() = storyEndsUnder("Speed")

    @Test
    fun `a story that ends under the sleep timer has the focus once it closes`() = storyEndsUnder("Sleep timer")

    @Test
    fun `a book that ends under a panel has the focus once it closes`() {
        show()
        endsUnder("Chapters") { state = finished(next = true) }
        press("OK")
        calls shouldContainExactly ["card PlayNextBook"]

        state = chapteredState()
        composeRule.waitForIdle()
        endsUnder("Speed") { state = finished(next = false) }
        press("Right", "OK")
        calls shouldContainExactly ["rate 2"]
    }

    @Test
    fun `the chapters say which are the story's, and that another one leaves it`() {
        val leaving = "This leaves The Ferryman's Bell. You can go back to it from the player."
        showStory()
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()
        composeRule.onNodeWithText("11 of 24").assertExists()
        focused(hasContentDescription("The Far Bank", substring = true))
        composeRule.onNodeWithText(leaving).assertDoesNotExist()

        press("Up", "Up")
        focused(hasContentDescription("The Bell-Founder", substring = true))
        composeRule.onNode(hasContentDescription("The Ferryman's Bell, chapters 9 to 14")).assertExists()
        composeRule.onNodeWithText(leaving).assertDoesNotExist()

        press("Down", "Down", "Down", "Down", "Down")
        focused(hasContentDescription("What the Bell Said", substring = true))
        press("Down")
        focused(hasContentDescription("Leaves The Ferryman's Bell.", substring = true))
        composeRule.onNodeWithText("After this part").assertExists()
        composeRule.onNodeWithText(leaving).assertExists()
        press("OK")
        calls shouldContainExactly ["chapter 14"]
        overlay shouldBe PlayerOverlay.None
    }

    @Test
    fun `once the story has ended, no chapter of it plays any more`() {
        part = PlayingPartUiState.Ended(storyEnded())
        show(endedCollection())
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()
        focused(hasContentDescription("Play from chapter 14: What the Bell Said", substring = true))
        composeRule.onNodeWithContentDescription("now playing", substring = true).assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // Native graphics: whether a title fits needs real glyph widths.
    fun `a chapter's title is never cut, as it may differ from the next one in its last words alone`() {
        val long = "The Long Way Round the Harbour and Back Again Before the Tide: the second crossing"
        val playing = chapteredState()
        show(playing.copy(chapters = playing.chapters.map { if (it.isCurrent) it.copy(title = long) else it }))
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()
        composeRule.onNodeWithText(long, useUnmergedTree = true).assertNotClipped()
    }

    @Test
    fun `no way back is promised that the server can't give, and a long name is left out`() {
        part = PlayingPartUiState.Playing(story(LONG_STORY), canComeBack = false)
        show(collection(current = 13))
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()
        press("Down")
        composeRule.onNodeWithText("This leaves the part.").assertExists()
    }

    @Test
    fun `the book itself has no such headings`() {
        show(collection())
        overlay = PlayerOverlay.ChapterPicker
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Before this part").assertDoesNotExist()
        composeRule.onNodeWithText("After this part").assertDoesNotExist()
    }

    @Test
    fun `the way back to a story comes first, in place of the one after a skip`() {
        part = PlayingPartUiState.Left(PartLeft(BookId("low-water"), "The Ferryman's Bell", chapterNumber = 11))
        placeLeft = 2 * MINUTE
        show(collection(current = 15))
        composeRule.onNodeWithText("Back to where I was").assertDoesNotExist()
        focused(hasContentDescription("Pause"))
        press("Down")
        focused(hasText("Back to The Ferryman's Bell") and hasContentDescription("Back to The Ferryman's Bell, chapter 11."))
        placeLeft = null
        press("OK")
        calls shouldContainExactly ["return to the story"]
        focused(hasContentDescription("Pause", substring = true))
    }

    @Test
    fun `a way back to a story with a long name says the part, and all of it aloud`() {
        part = PlayingPartUiState.Left(PartLeft(BookId("low-water"), LONG_STORY, chapterNumber = null))
        show(collection(current = 15))
        composeRule.onNodeWithText("Back to the part").assertExists()
        composeRule.onNode(hasContentDescription("Back to $LONG_STORY.")).assertExists()
    }
}
