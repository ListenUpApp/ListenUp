package com.calypsan.listenup.client.features.readingorder

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.calypsan.listenup.client.design.components.LocalAskServerAgain
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.features.readingorder.components.AddBooksSheet
import com.calypsan.listenup.client.features.seriesdetail.Cosmere
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.RestOfLibraryUi
import com.calypsan.listenup.client.testing.LARGEST_FONT_SCALE
import com.calypsan.listenup.client.testing.assertNotClipped
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sheet of books that could go in the order: what each row says, choosing, searching, and its button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h1600dp")
class AddBooksSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val log = ActionLog()
    private var dismissals = 0

    private fun render(state: AddBooksUiState = EditorFixtures.addBooks) {
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalAskServerAgain provides {}) {
                    AddBooksSheet(state = state, actions = log.actions, onDismiss = { dismissals++ })
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun book(title: String) = composeRule.onNode(isToggleable() and hasText(title))

    @Test
    fun `books are under the series they sit in`() {
        render()

        composeRule.onNodeWithText("Add books").assertExists()
        composeRule.onNodeWithText("Mistborn › Mistborn Era 1").assert(isHeading())
        composeRule.onNodeWithText("Mistborn › Mistborn Era 2").assert(isHeading())
        composeRule.onNodeWithText("Also in Cosmere").assert(isHeading())
    }

    @Test
    fun `the books of a series without sub-series are from the series`() {
        val only = EditorFixtures.addBooks.groups.first()
        render(EditorFixtures.addBooks.copy(groups = [only.copy(path = [])]))

        composeRule.onNodeWithText("Also in", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("From Cosmere").assert(isHeading())
        book("Secret History").assertExists()
    }

    @Test
    fun `a book in the order already says where, and can't be chosen`() {
        render()

        book("The Final Empire")
            .assert(hasText("Already in the order · 2"))
            .assertIsOn()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
    }

    @Test
    fun `a chosen book says where it will go, and any other just its number`() {
        render()

        book("Secret History").assert(hasText("Book 3.5 · will be added at the end")).assertIsOn()
        book("The Lost Metal").assert(hasText("Book 4")).assertIsOff().performClick()

        log.calls shouldBe ["toggle:tlm"]
    }

    @Test
    fun `the button counts the chosen books`() {
        render(EditorFixtures.addBooks.copy(selectedCount = 3))

        composeRule.onNodeWithText("Add 3 books").assertIsEnabled().performClick()

        log.calls shouldBe ["add"]
    }

    /** The sheet with Secret History ticked, in [partNames] or whole. */
    private fun withParts(
        partNames: List<String> = [],
        numberInOrder: Int? = null,
    ): AddBooksUiState.Ready {
        val group = EditorFixtures.addBooks.groups.first()
        val book =
            group.books.last().copy(
                partNames = partNames,
                hasParts = true,
                numberInOrder = numberInOrder,
                isSelected = numberInOrder == null || partNames.isNotEmpty(),
            )
        return EditorFixtures.addBooks.copy(groups = [group.copy(books = [book])], selectedParts = partNames.size)
    }

    private fun option(label: String) =
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText(label))

    @Test
    fun `a ticked book goes in whole, or in parts to choose`() {
        render(withParts())

        composeRule.onNodeWithContentDescription("How much of it").assertExists()
        option("Whole book").assertIsSelected()
        option("Choose parts…").assertIsNotSelected().performClick()

        log.calls shouldBe ["chooser:${PartChooserEvent.OpenForBook("sh")}"]
    }

    @Test
    fun `the chosen parts are named, and can be changed or given up for the whole book`() {
        render(withParts(["Salt and Ivory", "The Quiet Lighthouse"]).copy(selectedCount = 2))

        val parts = option("2 parts").assertIsSelected().assert(hasText("Salt and Ivory, The Quiet Lighthouse"))
        parts.fetchSemanticsNode().config[SemanticsActions.OnClick].label shouldBe "Change"
        parts.performClick()
        option("Whole book").assertIsNotSelected().performClick()
        composeRule.onNodeWithText("Add 2 parts").assertIsEnabled()

        log.calls shouldBe ["chooser:${PartChooserEvent.OpenForBook("sh")}", "whole:sh"]
    }

    @Test
    fun `a book in the order already can still go in again in parts`() {
        render(withParts(numberInOrder = 4))

        option("Whole book").assertDoesNotExist()
        option("Choose parts…").assertExists()
    }

    @Test
    fun `books and parts together are counted as one`() {
        render(EditorFixtures.addBooks.copy(selectedCount = 3, selectedParts = 2))

        composeRule.onNodeWithText("Add 3 to the order").assertIsEnabled()
    }

    @Test
    fun `with nothing chosen the button is off`() {
        render(EditorFixtures.addBooks.copy(selectedCount = 0))

        composeRule.onNodeWithText("Add").assertIsNotEnabled()
    }

    @Test
    fun `the search goes to the shared code, and finding nothing is said`() {
        render(EditorFixtures.addBooks.copy(query = "zzz", groups = []))

        composeRule.onNodeWithText("No books match that search.").assertExists()
        composeRule.onNode(hasSetTextAction() and hasText("Search your library")).assertDoesNotExist()
        composeRule.onNode(hasSetTextAction()).performTextInput("a")
        composeRule.waitForIdle()

        log.calls.single().startsWith("query:") shouldBe true
    }

    /** Winter Tales, a book from outside the series. */
    private val guest =
        AddableBookUi(
            book = Cosmere.book("wt", "Winter Tales", "other", null).copy(authors = [BookContributor("c", "Ann Radcliffe")]),
            sequence = null,
            numberInOrder = null,
            isSelected = false,
            hasParts = true,
        )

    private fun searching(rest: RestOfLibraryUi) =
        EditorFixtures.addBooks.copy(query = "winter", groups = [], selectedCount = 0, restOfLibrary = rest)

    @Test
    fun `a search goes through the rest of the library too, after the series`() {
        render(searching(RestOfLibraryUi(FeatureAvailability.Available, [guest])))

        composeRule.onNodeWithText("From Cosmere").assert(isHeading())
        composeRule.onNodeWithText("No books match that search.").assertExists()
        composeRule.onNodeWithText("From the rest of your library").assert(isHeading())
        book("Winter Tales").assert(hasText("Ann Radcliffe · 1h 0m")).assertIsOff().performClick()

        log.calls shouldBe ["toggle:wt"]
    }

    @Test
    fun `a chosen book without a number starts its line with a capital`() {
        val group = EditorFixtures.addBooks.groups.first()
        render(EditorFixtures.addBooks.copy(groups = [group.copy(books = [guest.copy(isSelected = true)])]))

        book("Winter Tales").assert(hasText("Will be added at the end"))
    }

    @Test
    fun `a ticked guest asks how much of it, as any book does`() {
        render(searching(RestOfLibraryUi(FeatureAvailability.Available, [guest.copy(isSelected = true)])))

        option("Whole book").assertIsSelected()
        option("Choose parts…").performClick()

        log.calls shouldBe ["chooser:${PartChooserEvent.OpenForBook("wt")}"]
    }

    private val olderServer = FeatureAvailability.NeedsNewerServer("0.9.22", "0.9.20", isAdmin = false)

    @Test
    fun `on an older server the whole book goes in, and its parts say what they need`() {
        render(withParts().copy(partsSupport = olderServer))

        option("Whole book").assertIsSelected()
        composeRule.onNode(hasClickAction() and hasText("Choose parts")).assert(hasText(NEEDS)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Adding part of a book needs a newer server").assertExists()
        composeRule.onNodeWithText("Ask the person who runs your server to update it.").assertExists()
        log.calls shouldBe []
    }

    @Test
    fun `on an older server the reason takes the place of the rest of the library`() {
        render(searching(RestOfLibraryUi(olderServer, [])))

        val reason = composeRule.onNode(hasClickAction() and hasText(NEEDS))
        reason.assert(hasText("for books from outside the series")).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Adding books from outside the series needs a newer server").assertExists()
    }

    @Test
    fun `a server never reached asks to connect`() {
        render(searching(RestOfLibraryUi(FeatureAvailability.ServerUnknown, [])))

        composeRule.onNode(hasClickAction() and hasText("Connect to your server to change this")).assertExists()
        composeRule.onNodeWithText("for books from outside the series").assertDoesNotExist()
    }

    @Test
    fun `Cancel closes it`() {
        render()

        composeRule.onNodeWithText("Cancel").performClick()

        dismissals shouldBe 1
    }

    @Test
    @Config(qualifiers = "w320dp-h3000dp")
    fun `at the largest font on a narrow phone its rows and buttons are whole`() {
        RuntimeEnvironment.setFontScale(LARGEST_FONT_SCALE)
        render()

        [
            "Mistborn › Mistborn Era 1",
            "Secret History",
            "Book 3.5 · will be added at the end",
            "Cancel",
            "Add 1 book",
        ].forEach { composeRule.onNodeWithText(it, useUnmergedTree = true).assertNotClipped() }
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land")
    fun `on a phone lying on its side the list has room`() {
        render()

        val list = composeRule.onNode(hasScrollToIndexAction())
        list.getUnclippedBoundsInRoot().height shouldBeGreaterThan 160.dp
        list.performScrollToNode(hasText("Add 1 book"))
        composeRule.onNodeWithText("Add 1 book").assertIsDisplayed()
    }

    private companion object {
        const val NEEDS = "Needs ListenUp server 0.9.22 or newer"
    }
}
