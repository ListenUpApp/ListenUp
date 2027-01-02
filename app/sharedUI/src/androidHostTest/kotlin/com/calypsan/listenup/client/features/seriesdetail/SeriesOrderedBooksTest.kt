package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.inProgressAt
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.ResumeOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import com.calypsan.listenup.core.BookId
import io.kotest.matchers.collections.shouldBeSorted
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The series page's books in Publication order and in a user-made one, and the Continue button above them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h3000dp")
class SeriesOrderedBooksTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val openedBooks = mutableListOf<String>()
    private val playedBooks = mutableListOf<String>()
    private val playedParts = mutableListOf<String>()
    private val openedParts = mutableListOf<String>()
    private var foldTaps = 0

    private fun render(
        state: SeriesDetailUiState.Ready,
        wide: Boolean = false,
        fontScale: Float = 1f,
    ) {
        val hierarchy =
            SeriesPageHierarchyActions(
                onPlayPart = { playedParts += it },
                onOpenPart = { openedParts += it },
                onToggleNotInOrder = { foldTaps++ },
            )
        val open: (String) -> Unit = { openedBooks += it }
        val play: (String) -> Unit = { playedBooks += it }
        composeRule.setContent {
            MaterialTheme {
                AtFontScale(fontScale) {
                    if (wide) {
                        WideSeriesDetailContent(state, {}, open, play, {}, {}, {}, hierarchy)
                    } else {
                        NarrowSeriesDetailContent(state, {}, open, play, {}, {}, {}, hierarchy)
                    }
                }
            }
        }
    }

    private fun row(title: String) = composeRule.onNode(hasClickAction() and hasText(title))

    private fun top(title: String) = row(title).getUnclippedBoundsInRoot().top.value

    private fun hasState(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    private val hasNoState = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)

    @Test
    fun `Publication order is one flat list under each book's year, undated last`() {
        render(CosmereOrders.publication)

        row("Elantris").assert(hasText("2005"))
        row("Warbreaker").assert(hasText("No date"))
        listOf("Elantris", "The Final Empire", "The Hero of Ages", "Warbreaker").map(::top).shouldBeSorted()
        composeRule.onNodeWithText("Also in Cosmere").assertDoesNotExist()
    }

    @Test
    fun `a user-made order's row reads as its place, title, series and progress, and opens the book`() {
        render(CosmereOrders.ultimate)

        row("Elantris").assertTextEquals("1", "Elantris", "Elantris · Finished")
        row("The Final Empire").assertTextEquals("2", "The Final Empire", "Mistborn Era 1 · Book 1 · Finished")
        row("The Hero of Ages").assertTextEquals("3", "The Hero of Ages", "Mistborn Era 1 · Book 3 · 42%").performClick()

        openedBooks shouldBe ["hoa"]
        composeRule.onNodeWithText("Also in Cosmere").assertDoesNotExist()
    }

    @Test
    fun `a book sitting straight in a parent is also in it, and the next unstarted one is up next`() {
        val alsoIn =
            CosmereOrders.row(
                number = 8,
                book = Cosmere.warbreaker,
                place = BookPlaceUi("Cosmere", isAlsoIn = true, sequence = null),
            )
        val page = CosmereOrders.withList { copy(rows = rows + alsoIn, notInOrder = []) }
        render(page.copy(resumeBook = page.resumeBook?.copy(order = ResumeOrderUi(CosmereOrders.ULTIMATE, 8, total = 12))))

        row("Warbreaker").assertTextEquals("8", "Warbreaker", "Also in Cosmere · Up next")
    }

    @Test
    fun `a numbered book sitting straight in a parent goes by its number there`() {
        val numbered =
            CosmereOrders.row(
                number = 8,
                book = Cosmere.warbreaker,
                place = BookPlaceUi("Cosmere", isAlsoIn = true, sequence = "3"),
            )
        render(CosmereOrders.withList { copy(rows = rows + numbered, notInOrder = []) })

        row("Warbreaker").assert(hasText("Cosmere · Book 3"))
    }

    @Test
    fun `a book the order holds twice is listed at both places, and only one of them is next`() {
        val page =
            CosmereOrders.withList {
                copy(rows = rows + rows.first { it.number == 2 }.copy(entryId = "again", number = 4))
            }
        render(
            page.copy(
                entryProgress = emptyMap(),
                resumeBook = page.resumeBook?.copy(order = ResumeOrderUi(CosmereOrders.ULTIMATE, 2, total = 12)),
            ),
        )

        composeRule.onAllNodes(hasClickAction() and hasText("The Final Empire")).assertCountEquals(2)
        composeRule.onAllNodes(hasText("Up next", substring = true) and hasClickAction()).assertCountEquals(1)
        composeRule.onNode(hasClickAction() and hasText("4")).assert(hasText("The Final Empire"))
    }

    /** The Ultimate Read Order with a story of Warbreaker fourth, which Continue resumes. */
    private fun withStory(chapters: ShownChapters? = ShownChapters(11, 20)): SeriesDetailUiState.Ready {
        val story = CosmereOrders.story(4, "Salt and Ivory", Cosmere.warbreaker, chapters)
        val page = CosmereOrders.withList { copy(rows = rows + story, total = 4) }
        return page.copy(
            entryProgress = page.entryProgress + (story.entryId to EntryProgressUi.InProgress(39, 0.39f, 1_000L)),
            resumeTarget = Cosmere.warbreaker.id,
            resumeBook =
                page.resumeBook?.copy(
                    bookId = "wb",
                    title = "Salt and Ivory",
                    order = ResumeOrderUi(CosmereOrders.ULTIMATE, 4, total = 12),
                    part = BookPart(entryId = story.entryId, name = "Salt and Ivory"),
                ),
        )
    }

    @Test
    fun `a story is an entry by its own name, says where it is from and how far it got, and opens its sheet`() {
        render(withStory())

        val story = row("Salt and Ivory")
        story.assertTextEquals("4", "Salt and Ivory", "from Warbreaker · Ch\u00A011–20 · 39%")
        story.assertContentDescriptionEquals("4. Salt and Ivory, from Warbreaker, chapters 11 to 20. 39 percent")
        story.assert(hasState("Up next")).performClick()

        openedParts shouldBe ["entry-4"]
        openedBooks shouldBe []
    }

    @Test
    fun `a story of one chapter, and one whose chapters have no numbers`() {
        render(withStory(ShownChapters(11, 11)).copy(entryProgress = emptyMap(), resumeBook = null))

        row("Salt and Ivory")
            .assertTextEquals("4", "Salt and Ivory", "from Warbreaker · Ch\u00A011")
            .assertContentDescriptionEquals("4. Salt and Ivory, from Warbreaker, chapter 11.")
    }

    @Test
    fun `a story called as its book is part of the book, and a guest is from outside the series`() {
        val same = CosmereOrders.story(4, "Warbreaker", Cosmere.warbreaker, null)
        val guest =
            CosmereOrders.row(5, Cosmere.book("wt", "Winter Tales", "other", null), BookPlaceUi("", false, null)).copy(
                note = EntryNote.OutsideThisSeries,
            )
        val other =
            CosmereOrders.row(6, Cosmere.book("lt", "Low Tide", "other", null), BookPlaceUi("", false, null)).copy(
                note = EntryNote.OtherSeries("Harbour Lights", "2"),
            )
        render(CosmereOrders.withList { copy(rows = [same, guest, other]) })

        row("Warbreaker").assert(hasText("Part of the book"))
        row("Winter Tales").assert(hasText("Outside this series"))
        row("Low Tide").assert(hasText("Harbour Lights · Book 2"))
    }

    @Test
    fun `Continue names the story, its place in the order, and plays it`() {
        render(withStory())

        composeRule.onNodeWithText("Ultimate Read Order · 4 of 12").assertExists()
        composeRule.onNodeWithText("Continue Salt and Ivory").performClick()

        playedParts shouldBe ["entry-4"]
        playedBooks shouldBe []
    }

    @Test
    fun `Continue goes on with a book from outside the series too`() {
        val guest = Cosmere.book("wt", "Winter Tales", "other", null)
        val page = withStory()
        render(
            page.copy(
                resumeTarget = guest.id,
                resumeBook = page.resumeBook?.copy(bookId = "wt", title = "Winter Tales", part = null),
            ),
        )

        composeRule.onNodeWithText("Continue Winter Tales").performClick()

        playedBooks shouldBe ["wt"]
    }

    @Test
    fun `the books outside the order are folded into a last group that names them`() {
        render(CosmereOrders.ultimate)

        val group = row("Not in this order").assertHasClickAction().assert(hasState("Collapsed"))
        group.assert(hasText("1 book · Warbreaker")).assertTouchTargetAtLeast()
        composeRule.onNode(hasClickAction() and hasText("Warbreaker")).assertDoesNotExist()
        group.performClick()

        foldTaps shouldBe 1
    }

    @Test
    fun `unfolded, the group lists its books without a number`() {
        render(CosmereOrders.withList { copy(isNotInOrderCollapsed = false) })

        row("Not in this order").assert(hasState("Expanded"))
        row("Warbreaker").assertTextEquals("Warbreaker", "1h 0m")
    }

    /** Cosmere once its order is finished: Continue has moved on to Warbreaker, outside it. */
    private fun pastTheOrder() =
        CosmereOrders.withList { copy(isNotInOrderCollapsed = false) }.copy(
            finishedBookIds = setOf(Cosmere.elantris.id, Cosmere.finalEmpire.id, Cosmere.heroOfAges.id),
            bookProgress = emptyMap(),
            resumeTarget = Cosmere.warbreaker.id,
            resumeBook =
                CosmereOrders.ultimate.resumeBook?.copy(
                    bookId = "wb",
                    title = "Warbreaker",
                    seriesName = "Cosmere",
                    sequence = null,
                    order = null,
                ),
        )

    @Test
    fun `the next book says so when it is outside the order too`() {
        render(pastTheOrder())

        row("Warbreaker").assertTextEquals("Warbreaker", "1h 0m · Up next")
    }

    @Test
    fun `a next book already begun shows its progress, and TalkBack says it is next`() {
        val begun = pastTheOrder().copy(bookProgress = mapOf(Cosmere.warbreaker.id to inProgressAt(0.1f)))
        render(begun)

        row("Warbreaker").assertTextEquals("Warbreaker", "1h 0m · 10%").assert(hasState("Up next"))
        row("The Hero of Ages").assert(hasNoState)
    }

    @Test
    fun `a next place already begun is said to be next as well`() {
        render(CosmereOrders.ultimate)

        row("The Hero of Ages")
            .assertTextEquals("3", "The Hero of Ages", "Mistborn Era 1 · Book 3 · 42%")
            .assert(hasState("Up next"))
        row("Elantris").assert(hasNoState)
    }

    @Test
    fun `an order that holds every book has no group for the rest`() {
        render(CosmereOrders.withList { copy(notInOrder = []) })

        composeRule.onNodeWithText("Not in this order").assertDoesNotExist()
    }

    @Test
    fun `an order that holds only a story says it has the one book`() {
        val page = CosmereOrders.ultimate
        val story = CosmereOrders.story(1, "The Lost Chapter", Cosmere.warbreaker, chapters = null)
        render(CosmereOrders.withList { copy(rows = [story], total = 1, totalBooks = 1, notInOrder = page.books) })
        composeRule.onNodeWithText("By Simon · 1 of ${page.books.size} books").assertExists()
    }

    @Test
    fun `an order that holds only a story from outside the series says it has the one book`() {
        val page = CosmereOrders.ultimate
        val outside = Cosmere.warbreaker.copy(id = BookId("outside"), title = "Night Tales")
        val story = CosmereOrders.story(1, "The Lost Chapter", outside, chapters = null)
        render(CosmereOrders.withList { copy(rows = [story], total = 1, totalBooks = 1, notInOrder = page.books) })
        composeRule.onNodeWithText("By Simon · 1 book").assertExists()
    }

    @Test
    fun `an order with no books yet says so and shows the page's books`() {
        render(CosmereOrders.withList { copy(rows = [], notInOrder = [Cosmere.warbreaker], isNotInOrderCollapsed = false) })

        composeRule.onNodeWithText("By Simon · No books in this order yet").assertExists()
        row("Warbreaker").assertExists()
    }

    @Test
    fun `Continue names the order and the place it resumes`() {
        render(CosmereOrders.ultimate)

        composeRule.onNodeWithText("Continue The Hero of Ages").assertExists()
        composeRule.onNodeWithText("Ultimate Read Order · 3 of 12").assertExists()
    }

    @Test
    fun `Continue plays the book instead of opening it`() = continuePlays(wide = false)

    @Test
    fun `Continue plays the book on a wide page too`() = continuePlays(wide = true)

    private fun continuePlays(wide: Boolean) {
        render(CosmereOrders.ultimate, wide = wide)

        composeRule.onNodeWithText("Continue The Hero of Ages").performClick()

        playedBooks shouldBe ["hoa"]
        openedBooks shouldBe []
    }

    @Test
    fun `on a flat page in a user-made order the button names the book, and its place in the order`() {
        render(CosmereOrders.eraOne())

        composeRule.onNodeWithText("Start The Final Empire").assertExists()
        composeRule.onNodeWithText("Ultimate Read Order · 2 of 12").assertExists()
        composeRule.onNodeWithText("Start Book 1").assertDoesNotExist()
    }

    @Test
    fun `on a flat page past the end of its order the button still names the book, over its place in the series`() {
        val page = CosmereOrders.eraOne()
        val list = page.order.list as SeriesOrderList.Numbered
        render(
            page.copy(
                order = page.order.copy(list = list.copy(rows = list.rows.take(1), notInOrder = [Cosmere.heroOfAges])),
                finishedBookIds = setOf(Cosmere.finalEmpire.id),
                resumeTarget = Cosmere.heroOfAges.id,
                resumeBook = Cosmere.childPageUnderWay.resumeBook,
            ),
        )

        composeRule.onNodeWithText("Continue The Hero of Ages").assertExists()
        composeRule.onNodeWithText("Mistborn Era 1 · Book 3").assertExists()
    }

    @Test
    fun `at the largest font a row's words are drawn whole`() {
        render(CosmereOrders.ultimate, fontScale = 2f)

        composeRule
            .onNodeWithText("Mistborn Era 1 · Book 3 · 42%", useUnmergedTree = true)
            .assertNotClipped()
        composeRule
            .onNode(hasText("The Hero of Ages") and hasAnySibling(hasText("Mistborn Era 1", substring = true)), useUnmergedTree = true)
            .assertNotClipped()
    }

    @Test
    @Config(qualifiers = "w1280dp-h3000dp")
    fun `the wide grid keeps the places, the lines and the last group`() {
        render(CosmereOrders.ultimate, wide = true)

        composeRule.onNode(hasClickAction() and hasText("3") and hasText("Mistborn Era 1 · Book 3 · 42%")).assertExists()
        row("Not in this order").assertExists()
    }
}
