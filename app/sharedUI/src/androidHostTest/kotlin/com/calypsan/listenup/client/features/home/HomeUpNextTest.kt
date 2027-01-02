package com.calypsan.listenup.client.features.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.home.HomeStatsUiState
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.Windows
import com.calypsan.listenup.client.testing.assertNoMidWordBreaks
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.assertSideBySide
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The next book in a followed reading order comes first in Continue listening, on every width. */
@Config(qualifiers = Windows.PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Native graphics: the large-text checks need real glyph widths.
@RunWith(RobolectricTestRunner::class)
class HomeUpNextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val opened = mutableListOf<String>()

    private fun render(
        upNext: List<UpNextCard>,
        inProgress: List<ContinueListeningItem> = [],
        width: HomeWidth = HomeWidth.Compact,
        paneWidth: Dp = 400.dp,
        fontScale: Float = 1f,
        connectivity: HomeConnectivity = HomeConnectivity.Online,
        selection: HomeSelection = HomeSelection.None,
    ) = composeRule.setContent {
        MaterialTheme {
            AtFontScale(fontScale) {
                Box(Modifier.width(paneWidth)) {
                    HomeBody(
                        state = homeReady(HomeSlot.Absent, inProgress, connectivity = connectivity, upNext = upNext),
                        stats = HomeStatsUiState.Loading,
                        width = width,
                        actions = HomeActions.None.copy(onOpenBook = { opened += it }),
                        selection = selection,
                        appHeader = testAppHeader,
                        contentPadding = PaddingValues(),
                    )
                }
            }
        }
    }

    private fun three() =
        [
            upNextCard("o1", "Ultimate Read Order", "The Alloy of Law"),
            upNextCard("o2", "Discworld by theme", "Mort", number = 2),
            upNextCard("o3", "Robots first", "The Caves of Steel", number = 5),
        ]

    @Test
    fun `a phone card comes before the book in progress, says its place and order in one label, and opens its book`() {
        render([upNextCard()], [readyItem("babel", title = "Babel")])
        val label = "Up next in Ultimate Read Order: The Alloy of Law, book 8 of 12"
        assertSideBySide(
            composeRule.onNodeWithContentDescription(label),
            composeRule.onNodeWithContentDescription("Babel", substring = true),
        )
        composeRule.onNodeWithText("Up next · 8 of 12", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Ultimate Read Order", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(label).performClick()
        opened shouldBe ["next-in-ultimate"]
    }

    @Test
    fun `a story goes by its own name and says which book it is from, on screen and in its label`() {
        render([upNextCard(title = "Low Water", number = 1, story = "The Ferryman's Bell")])
        composeRule.onNodeWithText("Up next · 1 of 12", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("The Ferryman's Bell", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("from Low Water", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onAllNodesWithText("Ultimate Read Order", useUnmergedTree = true).assertCountEquals(0)
        composeRule
            .onNodeWithContentDescription(
                "Up next in Ultimate Read Order: The Ferryman's Bell, from Low Water, book 1 of 12",
            ).performClick()
        opened shouldBe ["next-in-ultimate"]
    }

    @Test
    fun `a story left halfway says how far it was heard, on a phone and on a tablet`() {
        render([upNextCard(title = "Low Water", number = 1, story = "The Ferryman's Bell", percent = 45)])
        composeRule.onNodeWithText("1h 39m left", useUnmergedTree = true).assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(
                "Up next in Ultimate Read Order: The Ferryman's Bell, from Low Water, book 1 of 12, 45 percent listened, " +
                    "1h 39m left",
            ).assertExists()
    }

    @Test
    fun `a story called the same as its book is part of the book`() {
        render([upNextCard(title = "Saltmarsh", number = 1, story = "Saltmarsh")])
        composeRule.onNodeWithText("Part of the book", useUnmergedTree = true).assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription("Up next in Ultimate Read Order: Saltmarsh, Part of the book, book 1 of 12")
            .assertExists()
    }

    @Test
    fun `cards that arrive after the books in progress are in view on a phone`() {
        var arrived by mutableStateOf(emptyList<UpNextCard>())
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.width(400.dp)) {
                    ContinueListeningSection(
                        items = List(4) { readyItem("book$it") },
                        upNext = arrived,
                        width = HomeWidth.Compact,
                        selection = HomeSelection.None,
                        onOpenBook = {},
                        onOpenInProgress = {},
                    )
                }
            }
        }
        composeRule.runOnIdle { arrived = three() }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Up next in Ultimate Read Order", substring = true).assertIsDisplayed()
    }

    @Test
    fun `with nothing in progress the row is there for Up next alone`() {
        render([upNextCard()])
        composeRule.onNodeWithText("Continue listening").assertIsDisplayed()
        upNextLabels(1)
    }

    @Test
    fun `three cards on a phone scroll with the books in progress after them`() {
        render(three(), [readyItem("babel", title = "Babel")])
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("Babel", substring = true))
        composeRule.onNodeWithContentDescription("Babel", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = Windows.SMALL_TABLET)
    fun `three cards on a small tablet leave a place for the book in progress`() {
        render(three(), [readyItem("babel", title = "Babel"), readyItem("emma")], HomeWidth.Medium, paneWidth = 600.dp)
        upNextLabels(2)
        composeRule.onNodeWithContentDescription("Babel", substring = true).assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription("Book emma", substring = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `one card on a tablet is a column like the books beside it`() {
        render([upNextCard()], [readyItem("babel", title = "Babel")], HomeWidth.Expanded, paneWidth = 1184.dp)
        val next = composeRule.onNodeWithContentDescription("Up next in", substring = true).getUnclippedBoundsInRoot()
        val babel = composeRule.onNodeWithContentDescription("Babel", substring = true).getUnclippedBoundsInRoot()
        (next.right < babel.left) shouldBe true
        next.right - next.left shouldBe babel.right - babel.left
        next.top shouldBe babel.top
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `three cards on a tablet are all there`() {
        render(three(), [readyItem("babel", title = "Babel")], HomeWidth.Expanded, paneWidth = 1184.dp)
        upNextLabels(3)
        composeRule.onNodeWithContentDescription("Babel", substring = true).assertIsDisplayed()
    }

    @Test
    fun `offline, a card that is not downloaded says it needs a connection and still opens`() {
        render([upNextCard(isDownloaded = false)], connectivity = HomeConnectivity.Offline)
        composeRule.onNodeWithText("Needs a connection", useUnmergedTree = true).assertExists()
        composeRule
            .onNodeWithContentDescription(
                "Up next in Ultimate Read Order: The Alloy of Law, book 8 of 12, not downloaded, needs a connection",
            ).assertHasClickAction()
            .performClick()
        opened shouldBe ["next-in-ultimate"]
    }

    @Test
    fun `offline, a downloaded card reads as usual`() {
        render([upNextCard()], connectivity = HomeConnectivity.Offline)
        composeRule.onNodeWithContentDescription("Up next in Ultimate Read Order: The Alloy of Law, book 8 of 12").assertExists()
    }

    @Test
    fun `a long press starts selecting with the card's book`() {
        val entered = mutableListOf<String>()
        render([upNextCard()], selection = HomeSelection.None.copy(onEnter = { entered += it }))
        composeRule
            .onNodeWithContentDescription("Up next in", substring = true)
            .performSemanticsAction(SemanticsActions.OnLongClick)
        entered shouldBe ["next-in-ultimate"]
    }

    @Test
    fun `while selecting, a tap picks the card's book and opens nothing`() {
        val toggled = mutableListOf<String>()
        render([upNextCard()], selection = HomeSelection.None.copy(isActive = true, onToggle = { toggled += it }))
        composeRule.onNodeWithContentDescription("Up next in", substring = true).performClick()
        toggled shouldBe ["next-in-ultimate"]
        opened shouldBe []
    }

    @Test
    fun `while selecting, a card not picked says so`() {
        render([upNextCard()], selection = HomeSelection.None.copy(isActive = true))
        composeRule.onNodeWithContentDescription("Up next in", substring = true).assertIsOff()
    }

    @Test
    fun `while selecting, a card that is picked says so`() {
        render([upNextCard()], selection = HomeSelection.None.copy(isActive = true, selectedIds = setOf("next-in-ultimate")))
        composeRule.onNodeWithContentDescription("Up next in", substring = true).assertIsOn()
    }

    @Test
    fun `at the largest text the place wraps between words and is drawn whole`() {
        render([upNextCard()], fontScale = 2f)
        composeRule
            .onNodeWithText("Up next · 8 of 12", useUnmergedTree = true)
            .assertNoMidWordBreaks()
            .assertNotClipped()
    }

    private fun upNextLabels(count: Int) {
        composeRule.onAllNodesWithContentDescription("Up next in", substring = true).assertCountEquals(count)
    }
}
