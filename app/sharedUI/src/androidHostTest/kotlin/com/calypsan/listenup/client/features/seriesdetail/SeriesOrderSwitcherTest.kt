package com.calypsan.listenup.client.features.seriesdetail

import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.calypsan.listenup.client.design.haptics.Haptics
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesCrumb
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderGroupUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.LARGEST_FONT_SCALE
import com.calypsan.listenup.client.testing.TalkBackOrder
import com.calypsan.listenup.client.testing.textLayout
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import io.kotest.matchers.collections.shouldBeSorted
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.unit.dp

/**
 * The series page's order switcher: the buttons, the sheet with every order, and the lines saying where the order
 * showing comes from.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h3000dp")
class SeriesOrderSwitcherTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var composeView: View
    private val chosen = mutableListOf<SeriesOrderChoiceUi>()
    private val opened = mutableListOf<String>()

    private val haptics = CountingHaptics()

    private val longNamed = named(LONG_NAME)

    /** Cosmere in an order called [name]. */
    private fun named(name: String) =
        CosmereOrders.ultimate.copy(
            order =
                CosmereOrders.ultimate.order.copy(
                    groups =
                        [
                            SeriesOrderGroupUi(
                                seriesId = "cosmere",
                                seriesName = "Cosmere",
                                isOwn = true,
                                options = [CosmereOrders.option("ultimate", name, isSelected = true)],
                            ),
                        ],
                ),
        )

    private fun render(
        state: SeriesDetailUiState.Ready,
        fontScale: Float = 1f,
    ) = render(fontScale) { state }

    private fun render(
        fontScale: Float = 1f,
        state: () -> SeriesDetailUiState.Ready,
    ) {
        composeRule.setContent {
            val view = LocalView.current
            SideEffect { composeView = view }
            // The app's own type: what fits a row depends on it.
            ListenUpTheme(dynamicColor = false) {
                AtFontScale(fontScale) {
                    CompositionLocalProvider(LocalHaptics provides haptics) {
                        SeriesDetailContent(
                            state = state(),
                            onBackClick = {},
                            onBookClick = {},
                            onPlayBook = {},
                            onContributorClick = {},
                            onShowAuthors = {},
                            onEditClick = {},
                            hierarchy =
                                SeriesPageHierarchyActions(
                                    onSeriesClick = { opened += it },
                                    onChooseOrder = { chosen += it },
                                ),
                        )
                    }
                }
            }
        }
    }

    private fun segment(name: String) = composeRule.onNode(isToggleable() and hasContentDescription(name))

    private fun sheetRow(name: String) = composeRule.onNode(isSelectable() and hasText(name))

    private fun openSheet() = composeRule.onNodeWithContentDescription("All reading orders").performClick()

    private fun actionLabelOf(name: String) =
        segment(name)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.OnClick)
            ?.label

    @Test
    fun `a single book with no orders made has no switcher`() {
        render(Cosmere.parentPage().copy(books = [Cosmere.elantris]))

        composeRule.onAllNodes(isToggleable()).assertCountEquals(0)
    }

    @Test
    fun `with no orders made there are the two built-in buttons, and no way to more`() {
        render(Cosmere.parentPage())

        composeRule.onAllNodes(isToggleable()).assertCountEquals(2)
        segment("Series order").assertIsOn().assert(radioButton)
        segment("Publication order").assertIsOff().assert(radioButton)
        composeRule.onNodeWithContentDescription("All reading orders").assertDoesNotExist()
    }

    @Test
    fun `the third button is the user-made order showing, selected`() {
        render(CosmereOrders.ultimate)

        segment(CosmereOrders.ULTIMATE).assertIsOn()
        segment("Series order").assertIsOff()
        segment(CosmereOrders.IN_WORLD).assertDoesNotExist()
    }

    @Test
    fun `tapping a button chooses its order`() {
        render(CosmereOrders.offered)

        segment("Publication order").performClick()
        segment(CosmereOrders.IN_WORLD).performClick()

        chosen shouldBe [SeriesOrderChoiceUi.Publication, SeriesOrderChoiceUi.UserMade("in-world")]
        composeRule.onNodeWithText("Reading orders").assertDoesNotExist()
    }

    @Test
    fun `the arrow opens the sheet without choosing, even when its order isn't showing`() {
        render(CosmereOrders.offered)

        openSheet()

        composeRule.onNodeWithText("Reading orders").assertExists()
        chosen shouldBe []
    }

    @Test
    fun `tapping the user-made order already showing opens the sheet, and says so beforehand`() {
        render(CosmereOrders.ultimate)

        actionLabelOf(CosmereOrders.ULTIMATE) shouldBe "choose another order"
        actionLabelOf("Series order") shouldBe null
        segment(CosmereOrders.ULTIMATE).performClick()

        composeRule.onNodeWithText("Reading orders").assertExists()
        chosen shouldBe []
    }

    @Test
    fun `the sheet lists the built-in orders, then the page's own, with the one showing selected`() {
        render(CosmereOrders.ultimate)

        openSheet()

        composeRule.onNodeWithText("Built in").assertExists()
        composeRule.onNodeWithText("Made for Cosmere").assertExists()
        sheetRow("Each sub-series in turn, then Cosmere's own books").assertExists()
        sheetRow("By Jess · 18 books").assertExists()
        sheetRow("By Simon · 12 books · Following").assertIsSelected().assert(radioButton)
        composeRule.onAllNodes(isSelectable() and selectedNode).assertCountEquals(1)
    }

    @Test
    fun `picking in the sheet chooses that order and closes it`() {
        render(CosmereOrders.ultimate)

        openSheet()
        sheetRow(CosmereOrders.IN_WORLD).performClick()
        composeRule.waitForIdle()

        chosen shouldBe [SeriesOrderChoiceUi.UserMade("in-world")]
        composeRule.onNodeWithText("Reading orders").assertDoesNotExist()
    }

    @Test
    fun `an order from a series above is under that series, with how much of it is here and who follows it`() {
        render(CosmereOrders.eraOne())

        openSheet()

        sheetRow("By Simon · 2 of 12 books are here · Following on Cosmere").assertIsSelected()
        composeRule.onAllNodesWithText("From Cosmere").assertCountEquals(2)
        composeRule
            .onNodeWithText("Choosing an order here changes Mistborn Era 1, not the series above it.")
            .assertExists()
    }

    @Test
    fun `an inherited built-in order says whose choice it is, on the page and in the sheet`() {
        val page = CosmereOrders.publication
        render(
            page.copy(
                order = page.order.copy(inheritedFrom = CosmereOrders.cosmere, groups = CosmereOrders.offered.order.groups),
            ),
        )

        composeRule.onNodeWithText("Following on Cosmere").assertExists()
        openSheet()
        sheetRow("By first release date · Following on Cosmere").assertIsSelected()
    }

    @Test
    fun `a page in its own order says who made it and how much of the page it covers`() {
        render(CosmereOrders.ultimate)

        composeRule.onNodeWithText("By Simon · 3 of 4 books").assertExists()
    }

    @Test
    fun `an order by someone not synced yet is counted without a name`() {
        val order = CosmereOrders.ultimate.order
        val nameless = order.groups.map { group -> group.copy(options = group.options.map { it.copy(makerName = null) }) }
        render(CosmereOrders.ultimate.copy(order = order.copy(groups = nameless)))

        composeRule.onNodeWithText("3 of 4 books").assertExists()
    }

    @Test
    fun `a sub-series in the order of a series above says how much is here, and links to the whole of it`() {
        render(CosmereOrders.eraOne())

        composeRule.onNodeWithText("From Cosmere").assertExists()
        composeRule
            .onNodeWithText(
                "2 of its 12 books are in Mistborn Era 1. Numbers are their places in the full order.",
            ).assertExists()
        // The same series chose and made it, which one line already says.
        composeRule.onNodeWithText("Following on Cosmere").assertDoesNotExist()
        composeRule.onNodeWithText("See the full order on Cosmere").performClick()

        opened shouldBe ["cosmere"]
    }

    @Test
    fun `a book the order holds twice is one of the books that are here`() {
        val page = CosmereOrders.eraOne()
        val list = page.order.list as SeriesOrderList.Numbered
        val twice = list.copy(rows = list.rows + list.rows.first().copy(entryId = "again", number = 7))
        render(page.copy(order = page.order.copy(list = twice)))

        composeRule
            .onNodeWithText(
                "2 of its 12 books are in Mistborn Era 1. Numbers are their places in the full order.",
            ).assertExists()
    }

    @Test
    fun `a choice made in between names the series that chose beside the one the order is from`() {
        render(CosmereOrders.eraOne(inheritedFrom = SeriesCrumb("mistborn", "Mistborn")))

        composeRule.onNodeWithText("Following on Mistborn").assertExists()
        composeRule.onNodeWithText("From Cosmere").assertExists()
    }

    @Test
    fun `more than eight orders can be searched, the built-in ones too`() {
        render(withOrders(9))

        openSheet()
        composeRule.onNode(hasSetTextAction() and hasText("Search 11 orders")).performTextInput("order 7")

        sheetRow("Order 7").assertExists()
        composeRule.onAllNodes(isSelectable()).assertCountEquals(1)
        composeRule.onNodeWithText("Built in").assertDoesNotExist()
    }

    @Test
    fun `a search that finds nothing says so`() {
        render(withOrders(9))

        openSheet()
        composeRule.onNode(hasSetTextAction()).performTextInput("zzz")

        composeRule.onNodeWithText("No orders match that search.").assertExists()
    }

    @Test
    fun `eight orders need no search`() {
        render(withOrders(8))

        openSheet()

        composeRule.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test
    fun `a long name shortens inside its button, which keeps its arrow and stays on one row`() {
        render(longNamed)

        val series = segment("Series order").getUnclippedBoundsInRoot()
        val third = segment(LONG_NAME).getUnclippedBoundsInRoot()
        third.top shouldBe series.top
        third.bottom shouldBe series.bottom
        third.right shouldBeLessThanOrEqualTo 360.dp
        composeRule.onNodeWithContentDescription("All reading orders").assertTouchTargetAtLeast()
        segment("Series order").assertTouchTargetAtLeast()
    }

    @Test
    @Config(qualifiers = "w393dp-h3000dp-440dpi")
    fun `at 440 dpi a name of any length keeps the three buttons`() = everyLengthKeepsTheButtons()

    @Test
    @Config(qualifiers = "w412dp-h3000dp-420dpi")
    fun `at 420 dpi a name of any length keeps the three buttons`() = everyLengthKeepsTheButtons()

    private fun everyLengthKeepsTheButtons() {
        var name by mutableStateOf("")
        render { named(name) }

        val lost =
            NAMES_OF_EVERY_LENGTH.filter { candidate ->
                name = candidate
                composeRule.waitForIdle()
                composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes().size != 3
            }

        lost shouldBe []
    }

    @Test
    fun `opening the sheet from the arrow is felt once`() {
        render(CosmereOrders.ultimate)

        openSheet()

        haptics.presses shouldBe 1
    }

    @Test
    fun `opening the sheet from the order already showing is felt once`() {
        render(CosmereOrders.ultimate)

        segment(CosmereOrders.ULTIMATE).performClick()

        haptics.presses shouldBe 1
    }

    @Test
    fun `opening the sheet from the full-width button is felt once`() {
        render(longNamed, fontScale = 2f)

        composeRule.onNodeWithText("Order: $LONG_NAME").performClick()

        composeRule.onNodeWithText("Reading orders").assertExists()
        haptics.presses shouldBe 1
    }

    @Test
    fun `at the largest font one full-width button names the order whole, and opens the sheet`() {
        render(longNamed, fontScale = 2f)

        composeRule.onAllNodes(isToggleable()).assertCountEquals(0)
        composeRule.onNodeWithText("Order: $LONG_NAME", useUnmergedTree = true).assertNotClipped()
        composeRule.onNodeWithText("Order: $LONG_NAME").performClick()

        composeRule.onNodeWithText("Reading orders").assertExists()
    }

    @Test
    @Config(qualifiers = "w390dp-h3000dp")
    fun `a name that fits at the usual size still gives way to the one button at the largest font`() {
        render(CosmereOrders.ultimate, fontScale = 2f)

        composeRule.onNodeWithText("Order: Ultimate Read Order").assertExists()
    }

    @Test
    fun `an order from above with no books yet says so`() {
        val page = CosmereOrders.eraOne()
        val empty = (page.order.list as SeriesOrderList.Numbered).copy(rows = [], total = 0, totalBooks = 0, notInOrder = page.books)
        render(page.copy(order = page.order.copy(list = empty)))

        composeRule.onNodeWithText("No books in this order yet").assertExists()
        composeRule.onNodeWithText("All of its books are in Mistborn Era 1.").assertDoesNotExist()
    }

    @Test
    fun `at the largest font the sheet's rows are drawn whole`() {
        // The sheet is a window of its own, which takes its font scale from the device.
        RuntimeEnvironment.setFontScale(LARGEST_FONT_SCALE)
        render(CosmereOrders.eraOne(), fontScale = LARGEST_FONT_SCALE)
        composeRule.onNodeWithText("Order: Ultimate Read Order").performClick()

        val detail = composeRule.onNodeWithText("By Simon · 2 of 12 books are here · Following on Cosmere", useUnmergedTree = true)
        detail.assertNotClipped()
        // Proof the scale reached the sheet: three lines at this size, two at the usual one.
        detail.textLayout().lineCount shouldBeGreaterThan 2
    }

    @Test
    fun `TalkBack reads the buttons, the arrow, the order's note, then its books`() {
        TalkBackOrder.enableAccessibility()
        render(CosmereOrders.eraOne())
        composeRule.waitForIdle()

        val stops = TalkBackOrder.of(composeView, composeRule)
        val places =
            [
                segment("Series order"),
                segment("Publication order"),
                segment(CosmereOrders.ULTIMATE),
                composeRule.onNodeWithContentDescription("All reading orders"),
                composeRule.onNodeWithText("From Cosmere"),
                composeRule.onNodeWithText("See the full order on Cosmere"),
                composeRule.onNode(hasClickAction() and hasText("Mistborn Era 1 · Book 1 · Up next")),
                composeRule.onNode(hasClickAction() and hasText("Mistborn Era 1 · Book 3")),
            ].map { stops.indexOf(it.fetchSemanticsNode().id) }

        places.none { it == -1 } shouldBe true
        places.shouldBeSorted()
    }

    private fun withOrders(count: Int): SeriesDetailUiState.Ready =
        Cosmere.parentPage().copy(
            order =
                CosmereOrders.offered.order.copy(
                    groups =
                        [
                            SeriesOrderGroupUi(
                                seriesId = "cosmere",
                                seriesName = "Cosmere",
                                isOwn = true,
                                options = (1..count).map { CosmereOrders.option("o$it", "Order $it") },
                            ),
                        ],
                ),
        )

    private class CountingHaptics : Haptics {
        var presses = 0

        override fun selectionTick() = Unit

        override fun press() {
            presses++
        }

        override fun toggle(on: Boolean) = Unit

        override fun longPress() = Unit

        override fun thresholdActivate() = Unit

        override fun commit() = Unit

        override fun reject() = Unit
    }

    private companion object {
        const val LONG_NAME = "The Complete Cosmere Reading Order, Including Every Novella and Arcanum Unbounded"

        /** [LONG_NAME] cut at every letter, then again behind a narrow one, for twice as many widths. */
        val NAMES_OF_EVERY_LENGTH =
            LONG_NAME.indices.map { LONG_NAME.take(it + 1).trim() }.flatMap { name -> [name, "i$name"] }
        val radioButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        val selectedNode = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
    }
}
