package com.calypsan.listenup.client.features.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.features.library.LIBRARY_CARD_PROGRESS_TAG
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Spec §2.5 on Android: one label per card, author always, narrator only on wide windows, no now-playing marker. */
@RunWith(RobolectricTestRunner::class)
class ContinueListeningSectionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun babel() =
        ContinueListeningItem.Ready(
            bookId = "babel",
            book =
                ContinueListeningBook(
                    bookId = "babel",
                    title = "Babel",
                    authorNames = "R. F. Kuang",
                    narratorNames = "Chris Lew Kum Hoi",
                    coverPath = "/tmp/cover-babel.webp",
                    currentPositionMs = 8_310_000L, // 11.0% of the book, 18h 40m left
                    totalDurationMs = 75_510_000L,
                    lastPlayedAtMs = 0L,
                    isDownloaded = false,
                ),
        )

    /** A collection of stories, left in the one called [story]. */
    private fun lowWater(story: String = "The Ferryman's Bell") =
        ContinueListeningItem.Ready(
            bookId = "low-water",
            book =
                babel().book.copy(
                    bookId = "low-water",
                    title = "Low Water",
                    authorNames = "Ines Calloway",
                    part = BookPartInProgress(BookPart("bell", story), percent = 45, remainingMs = 5_940_000L),
                ),
        )

    private fun show(
        width: HomeWidth,
        item: ContinueListeningItem = babel(),
        onOpenBook: (String) -> Unit = {},
        onOpenInProgress: () -> Unit = {},
    ) = composeRule.setContent {
        MaterialTheme {
            ContinueListeningSection(
                items = [item, ContinueListeningItem.Loading("pending")],
                upNext = [],
                width = width,
                selection = HomeSelection.None,
                onOpenBook = onOpenBook,
                onOpenInProgress = onOpenInProgress,
            )
        }
    }

    @Test
    fun `a phone card is one label with author, percent and time left, and opens its book`() {
        var opened: String? = null
        show(HomeWidth.Compact, onOpenBook = { opened = it })

        composeRule.onNodeWithText("Continue listening").assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("Babel, by R. F. Kuang, 11 percent listened, 18h 40m left")
            .performClick()
        opened shouldBe "babel"
    }

    @Test
    fun `a tablet card adds who reads it`() {
        show(HomeWidth.Expanded)
        composeRule
            .onNodeWithContentDescription(
                "Babel, by R. F. Kuang, Read by Chris Lew Kum Hoi, 11 percent listened, 18h 40m left",
            ).assertIsDisplayed()
    }

    @Test
    fun `a book left in a story is that story's card, with where it is from and what is left of it`() {
        var opened: String? = null
        show(HomeWidth.Compact, item = lowWater(), onOpenBook = { opened = it })

        // The card says one label, so its words are only in the unmerged tree.
        composeRule.onNodeWithText("The Ferryman's Bell", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("from Low Water", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("1h 39m left", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Ines Calloway", useUnmergedTree = true).assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription("The Ferryman's Bell, from Low Water, 45 percent listened, 1h 39m left")
            .performClick()
        opened shouldBe "low-water"
    }

    @Test
    fun `the bar of a story's card is the story's own`() {
        show(HomeWidth.Compact, item = lowWater())

        composeRule
            .onNodeWithTag(LIBRARY_CARD_PROGRESS_TAG, useUnmergedTree = true)
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.45f, range = 0f..1f))
    }

    @Test
    fun `a story's card on a tablet also says who reads the book`() {
        show(HomeWidth.Expanded, item = lowWater())

        composeRule
            .onNodeWithContentDescription(
                "The Ferryman's Bell, from Low Water, Read by Chris Lew Kum Hoi, 45 percent listened, 1h 39m left",
            ).assertIsDisplayed()
    }

    @Test
    fun `a story called the same as its book is a part of the book`() {
        show(HomeWidth.Compact, item = lowWater(story = "Low Water"))

        composeRule
            .onNodeWithContentDescription("Low Water, Part of the book, 45 percent listened, 1h 39m left")
            .assertIsDisplayed()
    }

    @Test
    fun `the header says Continue listening and In Library opens the In progress Library`() {
        var opened = false
        show(HomeWidth.Compact, onOpenInProgress = { opened = true })
        composeRule.onNodeWithText("Continue listening").assertIsDisplayed()
        composeRule.onNodeWithText("In Library").performClick()
        opened shouldBe true
    }

    @Test
    fun `no card wears a now-playing marker`() {
        show(HomeWidth.Compact)
        composeRule.onAllNodesWithContentDescription("Now playing", substring = true).assertCountEquals(0)
    }
}
