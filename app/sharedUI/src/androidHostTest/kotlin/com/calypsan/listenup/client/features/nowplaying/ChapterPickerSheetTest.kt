package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import androidx.compose.ui.text.style.TextDirection
import com.calypsan.listenup.client.design.text.textDirection
import com.calypsan.listenup.client.design.text.ThemedFor
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Rule
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Test
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** §5.5.4 (PC1–PC4) on Android: opens centred on the current chapter, which says it is playing; a tap plays. */
@Config(qualifiers = "w412dp-h915dp")
@RunWith(RobolectricTestRunner::class)
class ChapterPickerSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val selected = mutableListOf<Int>()

    private fun sheet(
        current: Int,
        chapterRemainingMs: Long = 480_000,
        rtl: Boolean = false,
        chapters: List<PlayerChapterRow> = bookChapterRows(current),
        isOver: Boolean = false,
    ) {
        composeRule.setContent {
            ThemedFor(rtl) {
                ChapterPickerSheet(
                    chapters = chapters,
                    playingLeft = { chapterRemainingMs.milliseconds.inWholeMinutes.minutes },
                    onChapterSelected = { selected += it },
                    onDismiss = {},
                    isOver = isOver,
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `in a right-to-left layout a chapter's length reads left to right`() {
        sheet(current = 5, rtl = true)
        val clock = Regex("""\d+:\d{2}(:\d{2})?""")
        val length =
            composeRule.onAllNodes(
                SemanticsMatcher("a clock") { node ->
                    node.config
                        .getOrNull(SemanticsProperties.Text)
                        .orEmpty()
                        .any { clock.matches(it.text) }
                },
                useUnmergedTree = true,
            )[0]
        length.textDirection() shouldBe TextDirection.ContentOrLtr
    }

    @Test
    fun `it opens with the current chapter in view and centred`() {
        sheet(current = 38)
        val row = composeRule.onNodeWithTag(chapterRowTag(38)).fetchSemanticsNode().boundsInRoot
        val list = composeRule.onNodeWithTag(CHAPTER_LIST_TAG).fetchSemanticsNode().boundsInRoot
        (abs(row.center.y - list.center.y) < row.height) shouldBe true
    }

    @Test
    fun `the current row says it is playing and how long is left`() {
        sheet(current = 5, chapterRemainingMs = 480_000)
        composeRule.onNodeWithText("Playing · 8m left").assertExists()
        composeRule
            .onNodeWithTag(chapterRowTag(5))
            .assertIsSelected()
            .assert(hasContentDescription("Chapter 6, Bridge Four, now playing, 8 minutes left"))
    }

    @Test
    fun `where the book has ended no row plays, and the one it stopped in is in view`() {
        sheet(current = 38, isOver = true)
        composeRule.onNodeWithText("Playing", substring = true, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag(chapterRowTag(38)).assertIsDisplayed().assertIsNotSelected()
    }

    @Test
    fun `TalkBack hears the time left in words, as long as it is`() {
        sheet(current = 5, chapterRemainingMs = 3_930_000)
        composeRule.onNodeWithText("Playing · 1h 5m left").assertExists()
        composeRule
            .onNodeWithTag(chapterRowTag(5))
            .assert(hasContentDescription("Chapter 6, Bridge Four, now playing, 1 hour 5 minutes left"))
    }

    @Test
    fun `TalkBack hears the last minute as less than a minute, never as none`() {
        sheet(current = 5, chapterRemainingMs = 42_000)
        composeRule
            .onNodeWithTag(chapterRowTag(5))
            .assert(hasContentDescription("Chapter 6, Bridge Four, now playing, less than a minute left"))
    }

    @Test
    fun `a chapter without a number has a row, is spoken by its name and is not in the count`() {
        fun rows(current: Int) =
            bookChapterRows(current).mapIndexed { i, row ->
                if (i == 1) row.copy(number = null, title = "Part One: The Harbour") else row
            }
        val total = bookChapterRows(0).size

        sheet(current = 0, chapters = rows(current = 0))

        composeRule.onNodeWithText("${total - 1} chapters · ", substring = true).assertExists()
        composeRule
            .onNodeWithTag(chapterRowTag(1))
            .assert(hasContentDescription("Play from Part One: The Harbour, ", substring = true))
    }

    @Test
    fun `playing a chapter without a number, its row says so by name`() {
        sheet(
            current = 1,
            chapters =
                bookChapterRows(1).mapIndexed { i, row ->
                    if (i == 1) row.copy(number = null, title = "Part One: The Harbour") else row
                },
        )

        composeRule
            .onNodeWithTag(chapterRowTag(1))
            .assertIsSelected()
            .assert(hasContentDescription("Part One: The Harbour, now playing, 8 minutes left"))
    }

    @Test
    fun `books and parts are headings over the chapters that begin them`() {
        sheet(current = 1, chapters = playerRows(omnibusChapters, current = 1))

        composeRule.onNodeWithText("The War of the Worlds").assert(isHeading())
        composeRule.onNode(hasContentDescription("Part One, 2 chapters, 20 minutes")).assert(isHeading()).assertHasNoClickAction()
        composeRule.onNodeWithTag(CHAPTER_LIST_TAG).performScrollToNode(hasText("The Time Machine"))
        composeRule.onNodeWithText("The Time Machine").assert(isHeading())
    }

    @Test
    fun `a part's own track is its heading, which plays it`() {
        sheet(current = 1, chapters = playerRows(omnibusChapters, current = 1))

        composeRule.onNodeWithTag(CHAPTER_LIST_TAG).performScrollToNode(hasTestTag(chapterRowTag(2)))
        composeRule
            .onNodeWithTag(chapterRowTag(2))
            .assert(isHeading())
            .assert(hasContentDescription("Play from Part Two, 1 chapter, 20 minutes"))
            .performClick()
        selected shouldBe [2]
    }

    @Test
    fun `while a part's own track plays, its heading says so`() {
        sheet(current = 2, chapters = playerRows(omnibusChapters, current = 2))

        composeRule
            .onNodeWithTag(chapterRowTag(2))
            .assertIsSelected()
            .assert(hasContentDescription("Part Two, now playing, 8 minutes left"))
        composeRule.onNodeWithText("Playing · 8m left").assertExists()
    }

    @Test
    fun `other rows say what a tap does`() {
        sheet(current = 5)
        composeRule
            .onNodeWithTag(chapterRowTag(6))
            .assert(hasContentDescription("Play from chapter 7: Anything Reasonable, 33:18"))
    }

    @Test
    fun `rows show the chapter's duration, and the header sums the book`() {
        sheet(current = 5)
        composeRule.onNodeWithText("75 chapters · 45h 30m").assertExists()
        composeRule.onNodeWithText("33:18").assertExists()
    }

    @Test
    fun `a tap reports the chapter's index`() {
        sheet(current = 5)
        composeRule.onNodeWithTag(chapterRowTag(6)).performClick()
        selected shouldBe [6]
    }

    @Test
    fun `each row keeps a 48dp target`() {
        sheet(current = 5)
        composeRule.onNodeWithTag(CHAPTER_LIST_TAG).performScrollToNode(hasTestTag(chapterRowTag(6)))
        composeRule.onNodeWithTag(chapterRowTag(6)).assertTouchTargetAtLeast()
    }
}
