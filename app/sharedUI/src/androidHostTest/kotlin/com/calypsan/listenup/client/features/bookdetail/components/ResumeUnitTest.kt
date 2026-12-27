package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.presentation.bookdetail.CurrentChapter
import com.calypsan.listenup.client.presentation.bookdetail.FinishedSpan
import com.calypsan.listenup.client.presentation.bookdetail.ReadingStage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ResumeUnitTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `in a book with parts the line leads with the part`() {
        composeRule.setContent {
            MaterialTheme {
                ResumeUnit(
                    readingStage = ReadingStage.InProgress,
                    currentChapter =
                        CurrentChapter(
                            index = 6,
                            number = 7,
                            title = "5",
                            startMs = 0,
                            elapsedInChapterMs = 0,
                            chapterId = "cx",
                            partTitle = "Part I",
                        ),
                    timeRemainingMs = 60_000L,
                    progress = 0.09f,
                    percent = 9,
                    finishedSpan = null,
                )
            }
        }

        composeRule.onNodeWithText("Part I · Ch. 7 · 5").assertExists()
    }

    @Test
    fun `a chapter shown as its part's header is named, without a number`() {
        composeRule.setContent {
            MaterialTheme {
                ResumeUnit(
                    readingStage = ReadingStage.InProgress,
                    currentChapter =
                        CurrentChapter(
                            index = 2,
                            number = null,
                            title = "Part One: The Harbour",
                            startMs = 0,
                            elapsedInChapterMs = 0,
                            chapterId = "cx",
                        ),
                    timeRemainingMs = 60_000L,
                    progress = 0.09f,
                    percent = 9,
                    finishedSpan = null,
                )
            }
        }
        composeRule.onNodeWithText("Part One: The Harbour").assertExists()
    }

    @Test
    fun `a track merged by hand reads as the part and its own name`() {
        composeRule.setContent {
            MaterialTheme {
                ResumeUnit(
                    readingStage = ReadingStage.InProgress,
                    currentChapter =
                        CurrentChapter(
                            index = 2,
                            number = null,
                            title = "Dawn",
                            startMs = 0,
                            elapsedInChapterMs = 0,
                            chapterId = "cx",
                            partTitle = "The First Part",
                        ),
                    timeRemainingMs = 60_000L,
                    progress = 0.09f,
                    percent = 9,
                    finishedSpan = null,
                )
            }
        }
        composeRule.onNodeWithText("The First Part · Dawn").assertExists()
    }

    @Test
    fun `in progress shows the current chapter, the time left and an 11 percent bar`() {
        composeRule.setContent {
            MaterialTheme {
                ResumeUnit(
                    readingStage = ReadingStage.InProgress,
                    currentChapter =
                        CurrentChapter(
                            index = 5,
                            number = 6,
                            title = "Bridge Four",
                            startMs = 0,
                            elapsedInChapterMs = 720_000,
                            chapterId = "cx",
                        ),
                    timeRemainingMs = (40 * 60 + 31) * 60_000L,
                    progress = 0.11f,
                    percent = 11,
                    finishedSpan = null,
                )
            }
        }
        composeRule.onNodeWithText("Ch. 6 · Bridge Four").assertExists()
        composeRule.onNodeWithText("40h 31m left").assertExists()
        composeRule
            .onNodeWithContentDescription("11 percent listened")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
    }

    @Test
    fun `the bar announces the shared percent, never one of its own from the fraction`() {
        composeRule.setContent {
            MaterialTheme {
                ResumeUnit(
                    readingStage = ReadingStage.InProgress,
                    currentChapter = null,
                    timeRemainingMs = 60_000L,
                    // 0.4%: a rounding of its own would announce 0.
                    progress = 0.004f,
                    percent = 1,
                    finishedSpan = null,
                )
            }
        }
        composeRule.onNodeWithContentDescription("1 percent listened").assertExists()
    }

    @Test
    fun `not started draws nothing`() {
        composeRule.setContent {
            MaterialTheme {
                ResumeUnit(
                    ReadingStage.NotStarted,
                    currentChapter = null,
                    timeRemainingMs = null,
                    progress = null,
                    percent = null,
                    finishedSpan = null,
                )
            }
        }
        composeRule.onNodeWithContentDescription("percent listened", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("left", substring = true).assertDoesNotExist()
    }

    @Test
    fun `finished replaces the bar with the dates it was read between`() {
        composeRule.setContent {
            MaterialTheme {
                ResumeUnit(
                    readingStage = ReadingStage.Finished,
                    currentChapter = null,
                    timeRemainingMs = null,
                    progress = null,
                    percent = null,
                    finishedSpan = FinishedSpan(startedAtMs = 1_770_854_400_000L, finishedAtMs = 1_772_496_000_000L),
                )
            }
        }
        composeRule.onNodeWithText("Finished ·", substring = true).assertExists()
        composeRule.onNodeWithText("2026", substring = true).assertExists()
        composeRule.onNodeWithContentDescription("percent listened", substring = true).assertDoesNotExist()
    }

    @Test
    fun `finished with no recorded date still says Finished`() {
        composeRule.setContent {
            MaterialTheme {
                ResumeUnit(
                    ReadingStage.Finished,
                    currentChapter = null,
                    timeRemainingMs = null,
                    progress = null,
                    percent = null,
                    finishedSpan = null,
                )
            }
        }
        composeRule.onNodeWithText("Finished").assertExists()
    }
}
