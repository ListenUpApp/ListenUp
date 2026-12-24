package com.calypsan.listenup.client.features.chaptereditor

import com.calypsan.listenup.client.testing.setOptionContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A chapter's menu on a server from before part and book titles: only those two wait, and the line under them says why. */
@RunWith(RobolectricTestRunner::class)
class ChapterHeadingsOnOldServerTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var started = 0

    private fun openMenu(chapter: Chapter = Chapter(id = "c0", title = "Opening credits", duration = 10_000, startTime = 0)) {
        composeRule.setOptionContent {
            MaterialTheme {
                ChapterEditRow(
                    chapter = chapter,
                    number = 1,
                    isSelected = false,
                    isPlaying = false,
                    onSelect = {},
                    onNudge = {},
                    onSnapToPlayhead = {},
                    onToggleLock = {},
                    menu =
                        ChapterRowMenuActions(
                            onRename = {},
                            onInsertBelow = {},
                            onPlayFromHere = {},
                            onDelete = {},
                            onStartPart = { started++ },
                            onStartBook = { started++ },
                            headings =
                                FeatureAvailability.NeedsNewerServer("0.9.2", serverVersion = "0.9.1", isAdmin = false),
                        ),
                    onEditTime = {},
                )
            }
        }
        composeRule.onNodeWithContentDescription("More", substring = true).performClick()
    }

    @Test
    fun `starting a part or a book is grayed, and everything else works`() {
        openMenu()

        composeRule.onNodeWithText("Start a part here").assertIsNotEnabled()
        composeRule.onNodeWithText("Start a book here").assertIsNotEnabled()
        for (item in ["Rename chapter", "Insert chapter below", "Play from here", "Delete chapter"]) {
            composeRule.onNodeWithText(item).assertIsEnabled()
        }
    }

    @Test
    fun `the reason explains and starts nothing`() {
        openMenu()

        composeRule.onNodeWithText("Needs ListenUp server 0.9.2 or newer").performClick()

        composeRule.onNodeWithText("Part and book titles need a newer server").assertExists()
        started shouldBe 0
    }

    @Test
    fun `a chapter that opens both has nothing grayed, so no reason either`() {
        openMenu(
            Chapter(
                id = "c0",
                title = "One",
                duration = 10_000,
                startTime = 0,
                partTitle = "Part One",
                bookTitle = "Book One",
            ),
        )

        composeRule.onNodeWithText("Needs ListenUp server 0.9.2 or newer").assertDoesNotExist()
    }

    @Test
    fun `a title's own row shows why it can't be changed, and a tap explains`() {
        var edited = false
        composeRule.setOptionContent {
            MaterialTheme {
                LazyColumn {
                    chapterMarkerHeaders(
                        chapter = Chapter(id = "c0", title = "One", duration = 10_000, startTime = 0, partTitle = "Part I"),
                        actions =
                            ChapterMarkerActions(
                                onEdit = { _, _ -> edited = true },
                                headings =
                                    FeatureAvailability.NeedsNewerServer("0.9.2", serverVersion = "0.9.1", isAdmin = false),
                            ),
                    )
                }
            }
        }

        composeRule.onNodeWithText("Needs ListenUp server 0.9.2 or newer").assertIsDisplayed()
        composeRule.onNodeWithText("Part I").performClick()

        composeRule.onNodeWithText("Part and book titles need a newer server").assertExists()
        edited shouldBe false
    }
}
