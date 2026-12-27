package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.features.discover.WithAvatarDependencies
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReaderFace
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.CurrentChapter
import com.calypsan.listenup.client.presentation.bookdetail.GroupedChapters
import com.calypsan.listenup.client.presentation.bookdetail.groupedChapters
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val SPAN_MS = 600_000L

private const val PART_ONE = "Play from Part I, 6 chapters, 1 hour 10 minutes"
private const val PART_TWO = "Play from Part II, 3 chapters, 40 minutes"

/**
 * A marked book's chapters under part headers. The fixtures go through the real [groupedChapters],
 * so nothing here re-derives the outline: Credits, then Part I (its own "Part I" chapter, then 1 to 6),
 * then Part II (its own "Part II" chapter, then 7 to 9). The two named chapters are their parts' headers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w800dp-h3000dp")
class BookChaptersGroupedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val book: List<Chapter> =
        ["Credits", "Part I", "1", "2", "3", "4", "5", "6", "Part II", "7", "8", "9"].mapIndexed { i, title ->
            Chapter(
                id = "c$i",
                title = title,
                duration = SPAN_MS,
                startTime = i * SPAN_MS,
                partTitle = title.takeIf { it.startsWith("Part") },
            )
        }

    private fun rowsOf(
        chapters: List<Chapter>,
        currentIndex: Int?,
    ) = chapters.mapIndexed { i, chapter ->
        ChapterUiModel(
            id = chapter.id,
            title = chapter.title,
            duration = "10:00",
            imageUrl = null,
            isCurrent = i == currentIndex,
            startMs = chapter.startTime,
            durationMs = chapter.duration,
        )
    }

    private fun current(
        chapters: List<Chapter>,
        index: Int,
    ) = CurrentChapter(
        index = index,
        number = ChapterNumbers.of(chapters).numberAt(index),
        title = chapters[index].title,
        startMs = chapters[index].startTime,
        elapsedInChapterMs = 0L,
        chapterId = chapters[index].id,
        you = ChapterReaderFace("me", "Simon Hull", isLive = false, isYou = true),
    )

    private val plays = mutableListOf<Long>()

    private fun render(
        currentIndex: Int? = 6,
        chapters: List<Chapter> = book,
        canPlay: Boolean = true,
        grouped: GroupedChapters? = chapters.groupedChapters(currentIndex),
    ) {
        composeRule.setContent {
            val rows = rowsOf(chapters, currentIndex)
            val window =
                currentIndex?.let { rows.subList((it - 2).coerceAtLeast(0), (it + 3).coerceAtMost(rows.size)) }
            WithAvatarDependencies {
                MaterialTheme {
                    BookChaptersSection(
                        chapters = rows,
                        preview = window ?: rows.take(5),
                        currentChapter = currentIndex?.let { current(chapters, it) },
                        canPlay = canPlay,
                        onPlayFromChapter = { plays += it },
                        grouped = grouped,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun openAll(count: Int = 10) {
        composeRule.onNodeWithText("All $count chapters").performClick()
        composeRule.waitForIdle()
    }

    private fun divider(sentence: String) = composeRule.onNodeWithContentDescription(sentence)

    private fun chapterRow(label: String) = composeRule.onNodeWithContentDescription(label)

    private val notAButton = SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick)

    private val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test
    fun `a chapter named for its part is the header, and the rows are numbered without it`() {
        render(currentIndex = 6)
        openAll()

        chapterRow("Play from chapter 1: Credits").assertIsDisplayed()
        chapterRow("Play from chapter 2: 1").assertIsDisplayed()
        chapterRow("Play from chapter 8: 7").assertIsDisplayed()
        chapterRow("Play from chapter 10: 9").assertIsDisplayed()
        composeRule.onAllNodesWithText("Part I", substring = true, useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun `a merged header is one stop, a heading and a button, and plays its own track`() {
        render(currentIndex = 6)
        openAll()

        divider(PART_TWO)
            .assert(isHeading())
            .assert(button)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        plays shouldBe [8 * SPAN_MS]
    }

    @Test
    fun `a merged header can't be played when the book can't`() {
        render(currentIndex = 6, canPlay = false)

        divider(PART_TWO).assert(isHeading()).assertIsNotEnabled().performClick()

        plays shouldBe []
    }

    @Test
    fun `a header whose first chapter has a name of its own is a heading and no button`() {
        val plain = book.map { if (it.title == "Part II") it.copy(title = "Landfall") else it }
        render(currentIndex = 9, chapters = plain)

        divider("Part II, 4 chapters, 40 minutes").assert(isHeading()).assert(notAButton)
        chapterRow("Play from chapter 8: Landfall").assertIsDisplayed()
    }

    @Test
    fun `a header shows its count and length quietly under its title`() {
        render(currentIndex = 6)
        openAll()

        composeRule.onNodeWithText("3 chapters · 40m", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a part that is only its merged track shows its length, never 0 chapters`() {
        val last = book.map { if (it.title == "9") it.copy(title = "Afterword", partTitle = "Afterword") else it }
        render(currentIndex = 9, chapters = last)
        openAll(count = 9)

        divider("Play from Afterword, 10 minutes").assert(button)
        composeRule.onNodeWithText("0 chapters", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a closed list with one numbered chapter offers all chapters, without a count`() {
        val short = book.filter { it.title in ["Credits", "Part I", "Part II"] }
        val rows = checkNotNull(short.groupedChapters(currentIndex = null)).rows
        render(currentIndex = null, chapters = short, grouped = GroupedChapters(rows, previewRows = rows.take(2)))

        composeRule.onNodeWithText("All chapters").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        divider("Play from Part II, 10 minutes").assertIsDisplayed()
    }

    @Test
    fun `the collapsed window is five numbered chapters, with the header it starts inside and the one it crosses`() {
        render(currentIndex = 6)

        divider(PART_ONE).assertIsDisplayed()
        divider(PART_TWO).assertIsDisplayed()
        chapterRow("Play from chapter 4: 3").assertIsDisplayed()
        chapterRow("Play from chapter 8: 7").assertIsDisplayed()
        chapterRow("Play from chapter 9: 8").assertDoesNotExist()
    }

    @Test
    fun `a window inside one part shows no other part's header`() {
        render(currentIndex = 3)

        divider(PART_ONE).assertIsDisplayed()
        divider(PART_TWO).assertDoesNotExist()
    }

    @Test
    fun `in a merged track your avatar sits on the header, in the closed list too`() {
        render(currentIndex = 8)

        divider("$PART_TWO. You're here.").assertIsDisplayed()
        chapterRow("Play from chapter 8: 7").assertIsDisplayed()
    }

    @Test
    fun `an omnibus heads each book above its parts, and numbers its chapters from 1 again`() {
        val omnibus =
            book.mapIndexed { i, chapter ->
                when (i) {
                    0 -> chapter.copy(bookTitle = "Book One")
                    8 -> chapter.copy(bookTitle = "Book Two")
                    else -> chapter
                }
            }

        render(currentIndex = 9, chapters = omnibus)
        openAll()

        composeRule.onNodeWithText("Book Two").assert(isHeading()).assert(notAButton)
        chapterRow("Play from chapter 7: 6").assertIsDisplayed()
        divider(PART_TWO).assert(button)
        // Indexed by its place in the whole list, not by its number: the row plays its own chapter (yours, here).
        chapterRow("Play from chapter 1: 7. You're here.").performClick()
        plays shouldBe [9 * SPAN_MS]
    }
}
