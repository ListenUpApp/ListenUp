package com.calypsan.listenup.client.features.readingorder

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.features.readingorder.components.AddBooksSheet
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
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
                AddBooksSheet(
                    seriesName = "Cosmere",
                    state = state,
                    actions = log.actions,
                    onDismiss = { dismissals++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun book(title: String) = composeRule.onNode(isToggleable() and hasText(title))

    @Test
    fun `books are under the series they sit in`() {
        render()

        composeRule.onNodeWithText("Add books from Cosmere").assertExists()
        composeRule.onNodeWithText("Mistborn › Mistborn Era 1").assert(isHeading())
        composeRule.onNodeWithText("Mistborn › Mistborn Era 2").assert(isHeading())
        composeRule.onNodeWithText("Also in Cosmere").assert(isHeading())
    }

    @Test
    fun `a series without sub-series needs no heading`() {
        val only = EditorFixtures.addBooks.groups.first()
        render(EditorFixtures.addBooks.copy(groups = [only.copy(path = [])]))

        composeRule.onNodeWithText("Also in", substring = true).assertDoesNotExist()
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

    @Test
    fun `with nothing chosen the button is off`() {
        render(EditorFixtures.addBooks.copy(selectedCount = 0))

        composeRule.onNodeWithText("Add 0 books").assertIsNotEnabled()
    }

    @Test
    fun `the search goes to the shared code, and finding nothing is said`() {
        render(EditorFixtures.addBooks.copy(query = "zzz", groups = []))

        composeRule.onNodeWithText("No books match that search.").assertExists()
        composeRule.onNode(hasSetTextAction() and hasText("Search books in Cosmere")).assertDoesNotExist()
        composeRule.onNode(hasSetTextAction()).performTextInput("a")
        composeRule.waitForIdle()

        log.calls.single().startsWith("query:") shouldBe true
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
}
