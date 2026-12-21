package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesCrumb
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.assertNoMidWordBreaks
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A series page opened to look at an order: it is marked, not selected, and one tap follows it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Native graphics: the large-text check needs real glyph widths.
@Config(qualifiers = "w360dp-h3000dp")
class SeriesJustLookingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val chosen = mutableListOf<SeriesOrderChoiceUi>()
    private val inWorld = SeriesOrderChoiceUi.UserMade("in-world")

    private fun render(
        state: SeriesDetailUiState.Ready,
        fontScale: Float = 1f,
    ) = composeRule.setContent {
        ListenUpTheme(dynamicColor = false) {
            AtFontScale(fontScale) {
                SeriesDetailContent(
                    state = state,
                    onBackClick = {},
                    onBookClick = {},
                    onPlayBook = {},
                    onContributorClick = {},
                    onShowAuthors = {},
                    onEditClick = {},
                    hierarchy = SeriesPageHierarchyActions(onChooseOrder = { chosen += it }),
                )
            }
        }
    }

    private fun segment(name: String) = composeRule.onNode(isToggleable() and hasContentDescription(name))

    private fun follow() = composeRule.onNodeWithContentDescription("Follow In-world chronology")

    @Test
    fun `the note names the order followed here, and Follow follows the one showing`() {
        render(CosmereOrders.justLooking())

        composeRule.onNodeWithText("Just looking. You follow Ultimate Read Order here.").assertExists()
        follow().assertTouchTargetAtLeast().performClick()

        chosen shouldBe [inWorld]
    }

    @Test
    @Config(qualifiers = "w1280dp-h1200dp")
    fun `a wide window has the note and Follow too`() {
        render(CosmereOrders.justLooking())

        composeRule.onNodeWithText("Just looking. You follow Ultimate Read Order here.").assertExists()
        follow().performClick()

        chosen shouldBe [inWorld]
    }

    @Test
    fun `a built-in order followed here is named too`() {
        render(CosmereOrders.justLooking(followed = SeriesOrderChoiceUi.Publication))

        composeRule.onNodeWithText("Just looking. You follow Publication order here.").assertExists()
        segment("Publication order").assertIsOn()
    }

    @Test
    fun `where nobody chose, the note says only that, and Series is the order selected`() {
        render(CosmereOrders.justLooking(followed = null))

        composeRule.onNodeWithText("Just looking.").assertExists()
        segment("Series order").assertIsOn()
    }

    @Test
    fun `the order looked at has its button, not selected, and tapping it follows it`() {
        render(CosmereOrders.justLooking())

        segment(CosmereOrders.IN_WORLD).assertIsOff().performClick()

        chosen shouldBe [inWorld]
        composeRule.onNodeWithText("Reading orders").assertDoesNotExist()
    }

    @Test
    fun `the sheet selects the order followed, not the one looked at`() {
        render(CosmereOrders.justLooking())

        composeRule.onNodeWithContentDescription("All reading orders").performClick()

        composeRule.onNode(isSelectable() and hasText("By Simon · 12 books · Following")).assertIsSelected()
        composeRule.onNode(isSelectable() and hasText("By Jess · 18 books")).assertIsNotSelected()
        val radios = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
        composeRule.onAllNodes(radios and selected).assertCountEquals(1)
    }

    @Test
    fun `a reading order followed from a series above says so in the sheet`() {
        render(CosmereOrders.justLooking(followedInheritedFrom = SeriesCrumb("shards", "The Shards")))

        composeRule.onNodeWithContentDescription("All reading orders").performClick()

        composeRule.onNode(isSelectable() and hasText("By Simon · 12 books · Following on The Shards")).assertIsSelected()
    }

    @Test
    fun `a built-in order followed from a series above says so in the sheet`() {
        render(
            CosmereOrders.justLooking(
                followed = SeriesOrderChoiceUi.Publication,
                followedInheritedFrom = SeriesCrumb("shards", "The Shards"),
            ),
        )

        composeRule.onNodeWithContentDescription("All reading orders").performClick()

        composeRule
            .onNode(isSelectable() and hasText("By first release date · Following on The Shards"))
            .assertIsSelected()
    }

    @Test
    fun `a page in the order followed has no note`() {
        render(CosmereOrders.ultimate)

        composeRule.onNodeWithText("Just looking", substring = true).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Follow ${CosmereOrders.ULTIMATE}").assertDoesNotExist()
    }

    @Test
    fun `at the largest text the note is drawn whole beside Follow`() {
        render(CosmereOrders.justLooking(), fontScale = 2f)

        composeRule
            .onNodeWithText("Just looking. You follow Ultimate Read Order here.", useUnmergedTree = true)
            .assertNoMidWordBreaks()
            .assertNotClipped()
        follow().assertTouchTargetAtLeast()
    }
}
