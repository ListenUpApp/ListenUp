package com.calypsan.listenup.client.features

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.api.dto.match.MatchReason
import com.calypsan.listenup.client.features.bookdetail.components.ResumeUnit
import com.calypsan.listenup.client.features.chaptereditor.chapterEditorSubtitle
import com.calypsan.listenup.client.features.chaptereditor.chapterLaneDescription
import com.calypsan.listenup.client.features.home.finishedMeta
import com.calypsan.listenup.client.features.match.displayText
import com.calypsan.listenup.client.features.nowplaying.bookChapterRows
import com.calypsan.listenup.client.features.nowplaying.chaptersSummary
import com.calypsan.listenup.client.presentation.bookdetail.FinishedSpan
import com.calypsan.listenup.client.presentation.bookdetail.ReadingStage
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val EVENING = Instant.parse("2026-12-14T12:00:00Z")

/** A count of one, and a book begun and finished on the same day, read as such. */
@RunWith(RobolectricTestRunner::class)
class OneChapterOneDayTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun reads(
        vararg expected: String,
        texts: @Composable () -> List<String>,
    ) {
        composeRule.setContent { texts().forEach { Text(it) } }
        expected.forEach { composeRule.onNodeWithText(it).assertExists() }
    }

    @Test
    fun `one chapter is not chapters`() =
        reads("1 chapter · 14m", "Low Water · 1 chapter", "Chapter timeline showing 1 chapter", "1 chapter", "1 chapter, not yours") {
            [
                chaptersSummary(bookChapterRows(current = 0).take(1), 14.minutes),
                chapterEditorSubtitle("Low Water", 1),
                chapterLaneDescription(1),
                MatchReason.SameChapterCount(1).displayText(),
                MatchReason.DifferentChapterCount(theirs = 1).displayText(),
            ]
        }

    @Test
    fun `more than one chapter is`() =
        reads("2 chapters · 14m", "Low Water · 2 chapters", "Chapter timeline showing 2 chapters") {
            [
                chaptersSummary(bookChapterRows(current = 0).take(2), 14.minutes),
                chapterEditorSubtitle("Low Water", 2),
                chapterLaneDescription(2),
            ]
        }

    @Test
    fun `heard within a day names that day once`() =
        reads("14m · 14 Dec", "14m · 8 Dec – 14 Dec") {
            [EVENING - 1.hours, EVENING - 6.days].map { started ->
                finishedMeta(
                    durationMs = 14.minutes.inWholeMilliseconds,
                    startedAtMs = started.toEpochMilliseconds(),
                    finishedAtMs = EVENING.toEpochMilliseconds(),
                    zone = TimeZone.UTC,
                )
            }
        }

    @Test
    fun `a book read within a day names that day once on its page`() {
        val finishedAtMs = EVENING.toEpochMilliseconds()
        composeRule.setContent {
            ResumeUnit(
                readingStage = ReadingStage.Finished,
                currentChapter = null,
                timeRemainingMs = null,
                progress = null,
                percent = null,
                finishedSpan = FinishedSpan(startedAtMs = finishedAtMs - 1.minutes.inWholeMilliseconds, finishedAtMs = finishedAtMs),
            )
        }
        composeRule.onNodeWithText(" – ", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Finished · ", substring = true).assertExists()
    }
}
