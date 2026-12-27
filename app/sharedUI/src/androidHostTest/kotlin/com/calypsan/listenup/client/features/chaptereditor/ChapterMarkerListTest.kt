package com.calypsan.listenup.client.features.chaptereditor

import com.calypsan.listenup.api.dto.PartOpening
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import com.calypsan.listenup.client.presentation.chaptereditor.PartSuggestion
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineGeometry
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineLane
import io.kotest.matchers.shouldBe
import org.junit.Rule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val BOOK_MS = 60_000L

/**
 * Markers in the editor's list: a header row above the chapter that carries one, the offer above
 * everything, and neither getting in the way of search or of a book that has no markers at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h2400dp")
class ChapterMarkerListTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()

    /** An offer that arrives after the list has settled, as it does once a rename makes the second match. */
    private var lateSuggestion by mutableStateOf<PartSuggestion?>(null)

    private val marked =
        [
            Chapter(id = "c1", title = "Credits", duration = 15_000L, startTime = 0L),
            Chapter(id = "c2", title = "Dawn", duration = 15_000L, startTime = 15_000L, partTitle = "The First Part"),
            Chapter(id = "c3", title = "Dusk", duration = 15_000L, startTime = 30_000L, bookTitle = "Omnibus One"),
        ]

    private fun render(
        chapters: List<Chapter> = marked,
        query: String = "",
        suggestion: PartSuggestion? = null,
    ) {
        composeRule.setContent {
            MaterialTheme {
                ChapterEditorContent(
                    chapters = chapters.numbered(),
                    bookDurationMs = BOOK_MS,
                    lane = TimelineLane(TimelineGeometry(windowStartMs = 0L, windowEndMs = BOOK_MS, widthPx = 1_000f)),
                    onLaneChange = {},
                    isWide = true,
                    selectedChapterId = null,
                    playheadMs = { null },
                    onSelect = {},
                    rowEdits =
                        ChapterRowEdits(
                            onNudge = { _, _ -> },
                            onSnapToPlayhead = {},
                            onToggleLock = {},
                            onEditTime = {},
                        ),
                    rowMenu = ChapterRowMenuActions({}, {}, null, {}),
                    query = query,
                    partSuggestion = suggestion ?: lateSuggestion,
                    markers =
                        ChapterMarkerActions(
                            onEdit = { id, tier -> calls += "edit:$id:$tier" },
                            onAcceptSuggestion = { calls += "accept" },
                            onDismissSuggestion = { calls += "dismiss" },
                        ),
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun text(value: String): SemanticsNodeInteraction = composeRule.onNodeWithText(value)

    @Test
    fun `a marker is a header row above the chapter that carries it`() {
        render()

        val tops =
            ["Credits", "The First Part", "Dawn", "Omnibus One", "Dusk"].map {
                text(it).assertIsDisplayed().getUnclippedBoundsInRoot().top
            }

        tops shouldBe tops.sorted()
    }

    @Test
    fun `tapping a header edits that marker at its own tier`() {
        render()

        text("The First Part").performClick()
        text("Omnibus One").performClick()

        calls shouldBe ["edit:c2:${ChapterMarkerTier.Part}", "edit:c3:${ChapterMarkerTier.Book}"]
    }

    @Test
    fun `a chapter shown as its part's header still has a row, with no number and every tool`() {
        render(chapters = marked.map { if (it.id == "c2") it.copy(title = "The First Part") else it })

        composeRule.onAllNodesWithText("The First Part").assertCountEquals(2)
        composeRule.onAllNodesWithContentDescription("Nudge back").assertCountEquals(3)
        composeRule.onNodeWithText("3", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `search is a flat result set, so headers step aside`() {
        render(query = "Daw")

        text("Dawn").assertIsDisplayed()
        text("The First Part").assertDoesNotExist()
    }

    @Test
    fun `a part says what became of the track below it, and who decided`() {
        val track = Chapter(id = "c1", title = "Part One", duration = 15_000L, startTime = 0L, partTitle = "Part One")
        render(
            chapters =
                [
                    track,
                    track.copy(id = "c2", startTime = 15_000L, title = "Dawn", partOpening = PartOpening.MERGED),
                    track.copy(id = "c3", startTime = 30_000L, partOpening = PartOpening.SEPARATE),
                ],
        )

        text("Merged with track below · Automatic").assertIsDisplayed()
        text("Merged with track below · Set by hand").assertIsDisplayed()
        text("Track below kept separate · Set by hand").assertIsDisplayed()
    }

    @Test
    fun `a part whose track simply isn't named after it says nothing about it`() {
        render()

        composeRule.onNodeWithText("rack below", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the merge mark is spoken, since it stands where a number would be read`() {
        render(chapters = marked.map { if (it.id == "c2") it.copy(title = "The First Part") else it })

        composeRule.onNodeWithContentDescription("Merged into the part’s header").assertExists()
    }

    @Test
    fun `the offer names the chapters it would mark`() {
        render(
            chapters = marked.map { it.copy(partTitle = null, bookTitle = null) },
            suggestion = PartSuggestion(["Part I", "Part II", "Part III"]),
        )

        text("3 chapters look like parts").assertIsDisplayed()
        text("Part I, Part II and Part III. Each becomes its part’s header and plays from there.").assertIsDisplayed()
    }

    @Test
    fun `the offer takes its answer in place`() {
        render(suggestion = PartSuggestion(["Part I", "Part II"]))

        text("Use as parts").performClick()
        text("Not now").performClick()

        calls shouldBe ["accept", "dismiss"]
    }

    @Test
    fun `an offer arriving while the list sits at its top comes into view`() {
        // Long enough to scroll: a list that fits has no place to hold.
        render(chapters = List(80) { Chapter(id = "c$it", title = "Chapter $it", duration = 500L, startTime = it * 500L) })
        composeRule.onNodeWithText("Chapter 0").assertIsDisplayed()

        lateSuggestion = PartSuggestion(["Part I", "Part II"])
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Use as parts").assertIsDisplayed()
    }

    @Test
    fun `no offer is drawn while searching, and none without one`() {
        render(query = "Daw", suggestion = PartSuggestion(["Part I", "Part II"]))

        text("Use as parts").assertDoesNotExist()
    }
}
