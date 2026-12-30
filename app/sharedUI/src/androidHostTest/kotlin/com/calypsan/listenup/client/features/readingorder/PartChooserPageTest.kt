package com.calypsan.listenup.client.features.readingorder

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.features.readingorder.partchooser.PartChooserPage
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import com.calypsan.listenup.client.presentation.readingorder.PartOverlapUi
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.LARGEST_FONT_SCALE
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.isLiveRegion
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Choosing which chapters of a book are a part of an order: its two ends, its name, the search, and whole stories. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h850dp")
class PartChooserPageTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val events = mutableListOf<PartChooserEvent>()
    private var state by mutableStateOf<PartChooserUiState>(ChooserFixtures.chapters())

    private fun render(
        initial: PartChooserUiState,
        fontScale: Float = 1f,
    ) {
        state = initial
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalNowPlayingInsets provides WindowInsets(bottom = 0.dp)) {
                    AtFontScale(fontScale) { PartChooserPage(state = state, onEvent = { events += it }) }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun show(next: PartChooserUiState) {
        state = next
        composeRule.waitForIdle()
    }

    private fun chapter(spoken: String): SemanticsNodeInteraction = composeRule.onNode(hasContentDescription(spoken) and hasClickAction())

    private fun button(text: String): SemanticsNodeInteraction = composeRule.onNode(hasText(text) and hasClickAction())

    private val list get() = composeRule.onNode(hasScrollToIndexAction())
    private val nameField get() = composeRule.onNode(hasSetTextAction())

    // ── The two ends ────────────────────────────────────────────────────────────

    @Test
    fun `a name that is too long stays as it was typed, says the limit, and can't be added`() {
        val name = "bell ".repeat(50).trim()
        render(ChooserFixtures.chapters(first = 11, last = 20).copy(name = name, isNameTooLong = true, canFinish = false))

        composeRule.onNodeWithText(name).assertExists()
        composeRule.onNodeWithText("Use 200 characters or fewer.").assertExists()
        button("Add part").assertIsNotEnabled()
    }

    @Test
    fun `it starts by asking for the first chapter, without a name or a button`() {
        render(ChooserFixtures.chapters())

        composeRule.onNodeWithText("Choose chapters").assertIsDisplayed()
        button("First chapter").assertTextContains("Choose one").assertIsSelected()
        button("Last chapter").assertTextContains("Not chosen")
        composeRule.onNodeWithText("Tap the chapter it starts with").assertIsDisplayed()
        composeRule.onNodeWithText("Add part").assertDoesNotExist()
        nameField.assertDoesNotExist()
    }

    @Test
    fun `a chapter says its place in the book, how long it is, and what a tap makes it`() {
        render(ChooserFixtures.chapters())

        val row = chapter("The Ferryman's Bell. Chapter 1 of 40, 11 minutes.")
        row.fetchSemanticsNode().config[SemanticsActions.OnClick].label shouldBe "make it the first chapter"
        row.performClick()

        events shouldBe [PartChooserEvent.PickChapter(1)]
        chapter("Foreword. 10 minutes.").assertIsDisplayed()
    }

    @Test
    fun `one chapter is enough to add, and the last one can still be chosen`() {
        render(ChooserFixtures.chapters(first = 1))

        composeRule.onNodeWithText("Tap the chapter it ends with").assertIsDisplayed()
        button("Last chapter").assertTextContains("Choose one").assertIsSelected()
        button("Add part").assertIsEnabled().performClick()

        events shouldBe [PartChooserEvent.Done]
    }

    @Test
    fun `the chosen run shows its ends, its length and its name`() {
        render(ChooserFixtures.chapters(first = 1, last = 4))

        button("First chapter").assertTextContains("1 · The Ferryman's Bell")
        button("Last chapter").assertTextContains("4 · Chapter 3")
        composeRule.onNodeWithText("4 chapters · 50m").assertIsDisplayed()
        nameField.assertTextContains("The Ferryman's Bell")
        val last = chapter("Chapter 3. Chapter 4 of 40, 14 minutes.").assertIsSelected()
        last.fetchSemanticsNode().config[SemanticsProperties.StateDescription] shouldBe "Last chapter"
    }

    @Test
    fun `choosing says what is chosen now, and opening a part to change it says nothing`() {
        render(ChooserFixtures.chapters(first = 1, last = 4, purpose = PartChooserPurpose.Change))
        val said = { composeRule.onNode(isLiveRegion()) }
        said().assertDoesNotExist()

        chapter("Chapter 5. Chapter 6 of 40, 16 minutes.").performClick()
        show(ChooserFixtures.chapters(first = 1, last = 6, purpose = PartChooserPurpose.Change))

        said()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.ContentDescription) shouldBe
            ["The Ferryman's Bell to Chapter 5. 6 chapters, 1 hour 21 minutes."]
    }

    @Test
    fun `an end goes to its chapter, and chooses it again`() {
        render(ChooserFixtures.chapters(first = 1, last = 4))
        list.performScrollToIndex(35)
        composeRule.waitForIdle()

        button("First chapter").performClick()
        composeRule.waitForIdle()

        events shouldBe [PartChooserEvent.MoveMarker(PartEnd.First)]
        chapter("The Ferryman's Bell. Chapter 1 of 40, 11 minutes.").assertIsDisplayed().assertIsFocused()
    }

    @Test
    fun `changing a part opens at its chapters, and saves`() {
        render(ChooserFixtures.chapters(first = 31, last = 40, purpose = PartChooserPurpose.Change))

        composeRule.onNodeWithText("Edit part").assertIsDisplayed()
        chapter("A Map of Small Hours. Chapter 31 of 40, 41 minutes.").assertIsDisplayed()
        button("Save").performClick()

        events shouldBe [PartChooserEvent.Done]
    }

    @Test
    fun `a part whose chapters were lost says so`() {
        render(ChooserFixtures.chapters(purpose = PartChooserPurpose.Change).copy(hasLostChapters = true))

        composeRule.onNodeWithText("Chapters changed.").assertIsDisplayed()
    }

    @Test
    fun `chapters another part has too are fine, and one line says so`() {
        val chosen = ChooserFixtures.chapters(first = 1, last = 12)
        render(chosen.copy(overlaps = [PartOverlapUi("Salt and Ivory", ShownChapters(11, 12))]))
        composeRule.onNodeWithText("Chapters 11 to 12 are also in Salt and Ivory. That’s fine.").assertIsDisplayed()

        show(chosen.copy(overlaps = [PartOverlapUi("Salt and Ivory", ShownChapters(11, 11))]))
        composeRule.onNodeWithText("Chapter 11 is also in Salt and Ivory. That’s fine.").assertIsDisplayed()

        show(chosen.copy(overlaps = [PartOverlapUi("One", ShownChapters(1, 2)), PartOverlapUi("Two", null)]))
        composeRule.onNodeWithText("Some of these chapters are also in One and Two. That’s fine.").assertIsDisplayed()

        val many = (1..23).map { PartOverlapUi("Story $it", null) }
        show(chosen.copy(overlaps = many))
        composeRule
            .onNodeWithText("Some of these chapters are also in Story 1, Story 2 and 21 more. That’s fine.")
            .assertIsDisplayed()
    }

    @Test
    fun `while it saves, the button waits and takes no second tap`() {
        render(ChooserFixtures.chapters(first = 1).copy(canFinish = false, isSaving = true))

        composeRule.onNodeWithText("Add part").assertDoesNotExist()
        composeRule.onNodeWithText("Tap the chapter it ends with").assertIsDisplayed()
    }

    @Test
    fun `while it saves, the name can't be changed`() {
        render(ChooserFixtures.chapters(first = 1))
        nameField.assertIsEnabled()

        show(ChooserFixtures.chapters(first = 1).copy(canFinish = false, isSaving = true))

        composeRule.onNode(hasText("The Ferryman's Bell") and hasText("Name")).assertIsNotEnabled()
    }

    // ── Leaving ─────────────────────────────────────────────────────────────────

    private fun leave() {
        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.waitForIdle()
    }

    private fun assertLeavesAtOnce() {
        leave()
        composeRule.onNodeWithText("Discard").assertDoesNotExist()
        events shouldBe [PartChooserEvent.Close]
    }

    private fun assertAsksFirst() {
        leave()
        events shouldBe []
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Discard").assertDoesNotExist()
        events shouldBe []

        leave()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.waitForIdle()
        events shouldBe [PartChooserEvent.Close]
    }

    @Test
    fun `leaving with chapters chosen asks before it drops them`() {
        render(ChooserFixtures.chapters())
        show(ChooserFixtures.chapters(first = 1))

        assertAsksFirst()
    }

    @Test
    fun `a part opened to change it and left as it was closes at once`() {
        render(ChooserFixtures.chapters(first = 1, last = 10, purpose = PartChooserPurpose.Change).copy(name = "The Bell"))

        assertLeavesAtOnce()
    }

    @Test
    fun `leaving with another name typed asks first`() {
        val opened = ChooserFixtures.chapters(first = 1, last = 10, purpose = PartChooserPurpose.Change).copy(name = "The Bell")
        render(opened)
        show(opened.copy(name = "The Bells"))

        assertAsksFirst()
    }

    @Test
    fun `what was put back as it was is nothing to lose`() {
        val opened = ChooserFixtures.chapters(first = 1, last = 10, purpose = PartChooserPurpose.Change)
        render(opened)
        show(ChooserFixtures.chapters(first = 1, last = 12, purpose = PartChooserPurpose.Change))
        show(opened)

        assertLeavesAtOnce()
    }

    @Test
    fun `stories left as they were ticked close at once`() {
        render(ChooserFixtures.stories(chosen = setOf(1)))

        assertLeavesAtOnce()
    }

    @Test
    fun `leaving with other stories ticked asks first`() {
        render(ChooserFixtures.stories(chosen = emptySet()))
        show(ChooserFixtures.stories(chosen = setOf(1)))

        assertAsksFirst()
    }

    @Test
    fun `chapters chosen before going back to the stories are not forgotten without asking`() {
        render(ChooserFixtures.stories(chosen = emptySet()))
        show(ChooserFixtures.chapters().copy(hasStories = true))
        show(ChooserFixtures.chapters(first = 1).copy(hasStories = true))

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        events shouldBe [PartChooserEvent.ChooseStories]
        events.clear()

        show(ChooserFixtures.stories(chosen = emptySet()))
        assertAsksFirst()
    }

    @Test
    fun `a choice on its way to be saved is not lost by leaving`() {
        render(ChooserFixtures.chapters())
        show(ChooserFixtures.chapters(first = 1).copy(canFinish = false, isSaving = true))

        assertLeavesAtOnce()
    }

    @Test
    fun `turning the device doesn't forget what was there on opening`() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            ListenUpTheme(dynamicColor = false) { PartChooserPage(state = state, onEvent = { events += it }) }
        }
        show(ChooserFixtures.chapters(first = 1))

        restoration.emulateSavedInstanceStateRestore()

        assertAsksFirst()
    }

    // ── The name ────────────────────────────────────────────────────────────────

    @Test
    fun `the name follows the first chapter, and what is typed goes to the shared code`() {
        render(ChooserFixtures.chapters(first = 1))
        nameField.assertTextContains("The Ferryman's Bell")

        show(ChooserFixtures.chapters(first = 11))
        nameField.assertTextContains("Salt and Ivory")
        nameField.performTextReplacement("Salt")
        composeRule.waitForIdle()

        events shouldBe [PartChooserEvent.Rename("Salt")]
        nameField.assertTextContains("Salt")
    }

    // ── The search ──────────────────────────────────────────────────────────────

    @Test
    fun `a result closes the search and is shown in the whole list`() {
        render(ChooserFixtures.chapters())
        composeRule.onNodeWithContentDescription("Search chapters").performClick()
        composeRule.waitForIdle()
        nameField.assertIsFocused().performTextReplacement("Map")
        composeRule.waitForIdle()
        events shouldBe [PartChooserEvent.ChangeQuery("Map")]
        show(ChooserFixtures.chapters(query = "Map"))

        // Its number among all the chapters, not among the ones found.
        chapter("A Map of Small Hours. Chapter 31 of 40, 41 minutes.").performClick()
        events.last() shouldBe PartChooserEvent.PickChapter(31)
        show(ChooserFixtures.chapters(first = 31))

        composeRule.onNodeWithText("Choose chapters").assertIsDisplayed()
        chapter("A Map of Small Hours. Chapter 31 of 40, 41 minutes.").assertIsDisplayed()
        chapter("Chapter 1. Chapter 32 of 40, 42 minutes.").assertExists()
    }

    @Test
    fun `Back in the search closes the search, not the page`() {
        render(ChooserFixtures.chapters())
        composeRule.onNodeWithContentDescription("Search chapters").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()

        events shouldBe [PartChooserEvent.ChangeQuery("")]
        composeRule.onNodeWithContentDescription("Close").performClick()
        events.last() shouldBe PartChooserEvent.Close
    }

    @Test
    fun `finding nothing is said`() {
        render(ChooserFixtures.chapters(query = "zzz"))

        composeRule.onNodeWithText("No chapters match that search.").assertIsDisplayed()
    }

    // ── Whole stories ───────────────────────────────────────────────────────────

    private fun story(name: String) = composeRule.onNode(isToggleable() and hasText(name))

    @Test
    fun `a collection offers its stories first, all of them in the book's place`() {
        render(ChooserFixtures.stories())

        composeRule.onNodeWithText("Choose parts").assertIsDisplayed()
        composeRule.onNodeWithText("4 stories in this book").assertIsDisplayed()
        story("Salt and Ivory").assertTextContains("Ch\u00A011–20 · 4h 10m").assertIsOn().performClick()
        story("Take the whole book out").assertIsOn().performClick()
        button("Select none").performClick()
        button("Choose chapters yourself").performClick()
        button("Add 4 parts").performClick()

        events shouldBe
            [
                PartChooserEvent.ToggleStory(1),
                PartChooserEvent.TakeBookOut(false),
                PartChooserEvent.SelectAllStories(false),
                PartChooserEvent.ChooseChapters,
                PartChooserEvent.Done,
            ]
    }

    @Test
    fun `with no story ticked there is nothing to add`() {
        render(ChooserFixtures.stories(chosen = [], bookLeaves = false))

        story("Salt and Ivory").assertIsOff()
        button("Add").assertIsNotEnabled()
        button("Select all").performClick()

        events shouldBe [PartChooserEvent.SelectAllStories(true)]
    }

    @Test
    fun `from the list of books to add, the stories go back to it, and no book is taken out`() {
        render(ChooserFixtures.stories(chosen = [0, 1], purpose = PartChooserPurpose.Use, bookLeaves = null))

        button("Use 2 parts").assertIsEnabled()
        composeRule.onNodeWithText("Take the whole book out").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Back").performClick()

        events shouldBe [PartChooserEvent.Close]
    }

    @Test
    fun `from the chapters of a collection, Back goes to its stories`() {
        render(ChooserFixtures.chapters().copy(hasStories = true))

        composeRule.onNodeWithContentDescription("Back").performClick()

        events shouldBe [PartChooserEvent.ChooseStories]
    }

    // ── Room ────────────────────────────────────────────────────────────────────

    @Test
    @Config(qualifiers = "w320dp-h700dp")
    fun `at the largest font the ends scroll with the list and the button stays`() {
        render(ChooserFixtures.chapters(first = 1, last = 4), fontScale = LARGEST_FONT_SCALE)

        composeRule.onNodeWithText("Add part", useUnmergedTree = true).assertIsDisplayed().assertNotClipped()
        composeRule.onNodeWithText("4 chapters · 50m").assertIsDisplayed().assertNotClipped()
        list.performScrollToIndex(20)
        composeRule.waitForIdle()

        chapter("Chapter 9. Chapter 20 of 40, 30 minutes.").assertIsDisplayed()
        composeRule.onNodeWithText("Add part").assertIsDisplayed()
        composeRule.onNodeWithText("First chapter").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w840dp-h400dp")
    fun `on a wide window the choice stands beside the chapters`() {
        render(ChooserFixtures.chapters(first = 1, last = 4))

        val ends = button("First chapter").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val rows = list.fetchSemanticsNode().boundsInRoot
        (ends.right <= rows.left) shouldBe true
    }
}
