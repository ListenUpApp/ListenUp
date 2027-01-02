package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.domain.chapter.MergedTrack
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.features.tv.LONG_STORY
import com.calypsan.listenup.client.features.tv.collection
import com.calypsan.listenup.client.features.tv.endedCollection
import com.calypsan.listenup.client.features.tv.nextStory
import com.calypsan.listenup.client.features.tv.story
import com.calypsan.listenup.client.features.tv.storyEnded
import com.calypsan.listenup.client.features.tv.twelveMinutesIn
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedBook
import com.calypsan.listenup.client.presentation.player.PartLeft
import com.calypsan.listenup.client.presentation.player.PartListened
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.testing.LARGEST_FONT_SCALE
import com.calypsan.listenup.client.testing.assertNoMidWordBreaks
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The player while one story of a collection plays as an entry of a reading order, and once it has ended. */
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Native graphics: the large-text check needs real glyph widths.
@Config(qualifiers = "w412dp-h915dp")
@RunWith(RobolectricTestRunner::class)
class PlayerPartTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val log = PartLog()

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent { ListenUpTheme(dynamicColor = false, content = content) }
        composeRule.waitForIdle()
    }

    private fun player(
        part: PlayingPartUiState = PlayingPartUiState.Playing(story()),
        state: PlayerUiState.Loaded = collection(),
    ) = show { NowPlayingWithPart(part = part, state = state, actions = log.actions) }

    private fun ended(ended: PartEnded) = player(PlayingPartUiState.Ended(ended), endedCollection())

    /** Presses the button that says [label], scrolled into view where the page is longer than the window. */
    private fun press(label: String) {
        val button = composeRule.onNodeWithText(label)
        if (!button.isDisplayed()) button.performScrollTo()
        button.assertTouchTargetAtLeast().performClick()
    }

    // ── While it plays ──────────────────────────────────────────────────────────

    @Test
    fun `the player goes by the story, says which book it is from, and how much of it is left`() {
        player()

        composeRule.onNodeWithText("The Ferryman's Bell").assertExists()
        composeRule.onNodeWithText("from Low Water and Other Stories").assertExists()
        composeRule.onNodeWithText("1h 48m left in this part").assertExists()
    }

    @Test
    fun `a story with its book's name is part of the book`() {
        player(state = collection(title = "The Ferryman's Bell"))

        composeRule.onAllNodesWithText("The Ferryman's Bell").assertCountEquals(1)
        composeRule.onNodeWithText("Part of the book").assertExists()
    }

    @Test
    fun `a story of another book changes nothing`() {
        player(PlayingPartUiState.Playing(story().copy(bookId = BookId("another"))))

        composeRule.onNodeWithText("Low Water and Other Stories").assertExists()
        composeRule.onNodeWithText("left in this part", substring = true).assertDoesNotExist()
    }

    @Test
    fun `after leaving it the book has its own name, with the way back to the story`() {
        player(PlayingPartUiState.Left(PartLeft(BookId("low-water"), "The Ferryman's Bell", chapterNumber = 11)), collection(current = 2))

        composeRule.onNodeWithText("Low Water and Other Stories").assertExists()
        press("Back to The Ferryman's Bell")
        log.asked shouldBe ["back"]
    }

    @Test
    fun `the mini player goes by the story`() {
        show {
            CompositionLocalProvider(LocalPlayerPart provides PlayerPart(PlayingPartUiState.Playing(story()), log.actions)) {
                NowPlayingBar(
                    state = collection(),
                    progress = { collection().twelveMinutesIn() },
                    isExpanded = false,
                    onTap = {},
                    onPrimary = {},
                    onSkipBack = {},
                    onKeepListening = {},
                    skipBackwardSec = 10,
                )
            }
        }

        composeRule.onNodeWithText("The Ferryman's Bell", useUnmergedTree = true).assertExists()
        // Only the placeholder on its cover has the book's name.
        composeRule.onAllNodesWithText("Low Water and Other Stories", useUnmergedTree = true).assertCountEquals(1)
    }

    // ── Its chapters ────────────────────────────────────────────────────────────

    /** [note] is right over the book's first chapter and the one after the story, and the story's own have its name. */
    private fun leavingStandsOverTheRestAlone(note: String) {
        for ([index, words] in [0 to note, 8 to "The Ferryman's Bell", 14 to note]) {
            composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
            val row = composeRule.onNodeWithTag(chapterRowTag(index)).getUnclippedBoundsInRoot().top
            val list = hasAnyAncestor(hasScrollToIndexAction())
            val over = composeRule.onAllNodes(hasText(words) and list)
            val gaps = List(over.fetchSemanticsNodes().size) { row - over[it].getUnclippedBoundsInRoot().bottom }
            withClue("'$words' over chapter $index") { gaps.count { it in 0.dp..24.dp } shouldBe 1 }
        }
        composeRule
            .onAllNodes(hasText("This leaves", substring = true) and !hasAnyAncestor(hasScrollToIndexAction()))
            .assertCountEquals(0)
    }

    /** A screen reader may land on any of them, far from the words over the first. */
    private fun everyRowOutsideSaysThatItLeaves() {
        for ([index, leaves] in [0 to true, 5 to true, 8 to false, 10 to false, 13 to false, 14 to true, 20 to true]) {
            composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
            val spoken =
                composeRule
                    .onNodeWithTag(chapterRowTag(index))
                    .fetchSemanticsNode()
                    .config[SemanticsProperties.ContentDescription]
                    .single()
            withClue(spoken) { spoken.endsWith(". Leaves The Ferryman's Bell.") shouldBe leaves }
        }
    }

    @Test
    fun `a part's heading that plays its opening chapter says that it leaves the story`() {
        val opening = Chapter("c0", "Part One", duration = 1_800_000, startTime = 0)
        val partOne =
            ChapterOutlineRow.PartHeader(
                title = "Part One",
                chapterId = "c0",
                chapterCount = 7,
                durationMs = 14_400_000,
                startMs = 0,
                mergedTrack = MergedTrack(opening, index = 0),
            )
        show {
            ChapterPickerSheet(
                chapters = collection().chapters.map { if (it.index == 0) it.copy(part = partOne) else it },
                playingLeft = { 18.minutes },
                onChapterSelected = log.actions.goToChapter,
                onDismiss = {},
                part = PlayingPartUiState.Playing(story()),
            )
        }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Show all chapters"))
        composeRule.onNodeWithText("Show all chapters").performClick()

        everyRowOutsideSaysThatItLeaves()
    }

    @Test
    fun `the chapter sheet holds the story's chapters until the rest are asked for`() {
        show {
            ChapterPickerSheet(
                chapters = collection().chapters,
                playingLeft = { 18.minutes },
                onChapterSelected = log.actions.goToChapter,
                onDismiss = {},
                part = PlayingPartUiState.Playing(story(), canComeBack = true),
            )
        }

        composeRule.onNodeWithText("6 chapters · 3h 0m").assertExists()
        composeRule.onNodeWithTag(chapterRowTag(8)).assertExists()
        composeRule.onNodeWithTag(chapterRowTag(7)).assertDoesNotExist()
        composeRule.onNodeWithText("This leaves", substring = true).assertDoesNotExist()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Show all chapters"))
        composeRule.onNodeWithTag(chapterRowTag(14)).assertDoesNotExist()

        composeRule.onNodeWithText("Show all chapters").assertTouchTargetAtLeast().performClick()

        composeRule.onNodeWithText("24 chapters · 12h 0m").assertExists()
        composeRule.onNodeWithText("Show all chapters").assertDoesNotExist()
        leavingStandsOverTheRestAlone("This leaves The Ferryman's Bell. You can go back to it from the player.")
        everyRowOutsideSaysThatItLeaves()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Show only this part"))
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Low Water"))
        composeRule.onNodeWithTag(chapterRowTag(0)).performClick()
        log.asked shouldBe ["chapter 0"]
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun `the tablet's chapter panel holds the story's chapters until the rest are asked for`() {
        player()

        composeRule.onNodeWithText("6 chapters · 3h 0m").assertExists()
        composeRule.onNodeWithTag(chapterRowTag(10)).assertExists()
        composeRule.onNodeWithTag(chapterRowTag(7)).assertDoesNotExist()

        composeRule.onNodeWithText("Show all chapters").assertHasClickAction().performClick()

        composeRule.onNodeWithText("24 chapters · 12h 0m").assertExists()
        leavingStandsOverTheRestAlone("This leaves The Ferryman's Bell.")
        everyRowOutsideSaysThatItLeaves()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun `a story that has ended is not left by choosing a chapter`() {
        ended(storyEnded())

        composeRule.onNodeWithText("Show all chapters").performClick()

        composeRule.onNodeWithText("24 chapters · 12h 0m").assertExists()
        composeRule.onNodeWithText("This leaves", substring = true).assertDoesNotExist()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        composeRule.onNodeWithContentDescription("Leaves", substring = true).assertDoesNotExist()
    }

    // ── Its end ─────────────────────────────────────────────────────────────────

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun `once the story has ended, no chapter of it plays any more`() {
        ended(storyEnded())

        composeRule.onNodeWithTag(chapterRowTag(13)).assertIsNotSelected().assertHasClickAction()
        composeRule.onNodeWithText("Playing", substring = true, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("now playing", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the end says how long the story was, what is next, and offers the rest of the book`() {
        ended(storyEnded())

        composeRule.onNodeWithText("3h 0m").assertExists()
        composeRule.onNodeWithContentDescription("Next in Saltmarsh, in story order", substring = true).assertExists()
        composeRule.onNodeWithText("How was it?").assertDoesNotExist()
        composeRule.onNodeWithText("left in this part", substring = true).assertDoesNotExist()
        press("Play next")
        press("Keep playing Low Water and Other Stories")
        log.asked shouldBe ["next", "keep playing"]
    }

    @Test
    fun `the end says when the story was heard, once that is known`() {
        val now = Clock.System.now().toEpochMilliseconds()
        ended(storyEnded().copy(listened = PartListened(startedAtMs = now, finishedAtMs = now)))

        composeRule.onNodeWithText("Finished today · 3h 0m", substring = true).assertExists()
    }

    @Test
    fun `a story with its book's name offers to keep playing the book`() {
        player(PlayingPartUiState.Ended(storyEnded()), endedCollection().run { copy(book = book.copy(title = "The Ferryman's Bell")) })

        press("Keep playing the book")
        log.asked shouldBe ["keep playing"]
    }

    @Test
    fun `the last story of an order says so and can be heard again`() {
        ended(storyEnded(next = null, completedOrder = "Saltmarsh, in story order", book = PartEndedBook.Over))

        composeRule.onNodeWithText("Saltmarsh, in story order", substring = true).assertExists()
        composeRule.onNodeWithText("Play next").assertDoesNotExist()
        press("Listen again")
        log.asked shouldBe ["again"]
    }

    @Test
    fun `once every story is heard it asks about the book, and the answer can be taken back`() {
        ended(storyEnded(book = PartEndedBook.MarkFinished))
        composeRule.onNodeWithText("You've heard every part of Low Water and Other Stories.").assertExists()
        press("Mark the book as finished")
        log.asked shouldBe ["mark"]
    }

    @Test
    fun `a book marked as finished says so, with Undo`() {
        ended(storyEnded(book = PartEndedBook.MarkedFinished))
        composeRule.onNodeWithText("Low Water and Other Stories is marked as finished.").assertExists()
        press("Undo")
        log.asked shouldBe ["undo"]
    }

    @Test
    fun `until what comes next is read, nothing stands for it`() {
        player(state = endedCollection())

        composeRule.onNodeWithText("Listen again").assertDoesNotExist()
        composeRule.onNodeWithText("Play next").assertDoesNotExist()
    }

    @Test
    fun `at the largest text the end wraps between words and is drawn whole`() {
        RuntimeEnvironment.setFontScale(LARGEST_FONT_SCALE)
        ended(storyEnded(next = nextStory(partName = LONG_STORY), book = PartEndedBook.MarkFinished))

        for (text in ["Play next", "You've heard every part of Low Water and Other Stories.", "Mark the book as finished"]) {
            composeRule
                .onNodeWithText(text, useUnmergedTree = true)
                .performScrollTo()
                .assertNoMidWordBreaks()
                .assertNotClipped()
        }
    }
}
