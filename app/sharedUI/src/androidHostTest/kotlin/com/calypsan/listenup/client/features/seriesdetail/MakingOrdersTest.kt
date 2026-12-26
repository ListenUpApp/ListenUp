package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.abs
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.features.shell.components.GlobalErrorSnackbar
import com.calypsan.listenup.client.presentation.seriesdetail.NewBooksNudgeUi
import com.calypsan.listenup.client.presentation.seriesdetail.NewOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import com.calypsan.listenup.client.testing.setOptionContent
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val NEEDS_NEWER = "Needs ListenUp server 0.9.21 or newer"

/** What the series page adds for someone who may make or change reading orders, and hides from everyone else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h3000dp")
class MakingOrdersTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()
    private var page by mutableStateOf(Cosmere.parentPage())
    private val hierarchy =
        SeriesPageHierarchyActions(
            onOpenNewOrder = { calls += "open" },
            onCreateOrder = { calls += "create:$it" },
            onClearNewOrderError = { calls += "clearError" },
            onDismissNewOrder = { calls += "dismiss" },
            onEditOrder = { calls += "edit:$it" },
        )

    private fun render(
        state: SeriesDetailUiState.Ready,
        fontScale: Float = 1f,
    ) {
        page = state
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                AtFontScale(fontScale) {
                    SeriesDetailContent(page, {}, {}, {}, {}, {}, {}, hierarchy)
                }
            }
        }
    }

    /** [this] for someone who may make orders, and change the Ultimate Read Order but not Jess's. */
    private fun SeriesDetailUiState.Ready.forMaker() =
        copy(
            canMakeOrders = true,
            order =
                order.copy(
                    groups =
                        order.groups.map { group ->
                            group.copy(options = group.options.map { it.copy(canEdit = it.orderId == "ultimate") })
                        },
                ),
        )

    private fun openSheet() = composeRule.onNodeWithContentDescription("All reading orders").performClick()

    // ── New ─────────────────────────────────────────────────────────────────────

    @Test
    fun `with no orders yet a + beside the two built-in buttons makes one`() {
        render(Cosmere.parentPage().forMaker())

        composeRule.onAllNodes(isToggleable()).assertCountEquals(2)
        val plus = composeRule.onNodeWithContentDescription("New reading order")
        plus.assertTouchTargetAtLeast()
        val group = composeRule.onNode(isToggleable() and hasContentDescription("Publication order"))
        plus.getUnclippedBoundsInRoot().left shouldBeGreaterThanOrEqualTo group.getUnclippedBoundsInRoot().right
        plus.performClick()

        calls shouldBe ["open"]
    }

    @Test
    fun `once there are orders the + gives way to the sheet's button, which closes the sheet`() {
        render(CosmereOrders.offered.forMaker())

        composeRule.onNodeWithContentDescription("New reading order").assertDoesNotExist()
        openSheet()
        composeRule.onNodeWithText("Everyone who can see Cosmere sees these orders.").assertExists()
        composeRule.onNodeWithText("New reading order").performClick()
        composeRule.waitForIdle()

        calls shouldBe ["open"]
        composeRule.onNodeWithText("Reading orders").assertDoesNotExist()
    }

    @Test
    fun `a reader without the permission sees no way to make or change an order`() {
        render(CosmereOrders.ultimate)

        composeRule.onNodeWithText("Edit").assertDoesNotExist()
        openSheet()

        composeRule.onNodeWithText("New reading order").assertDoesNotExist()
        composeRule.onAllNodesWithContentDescription("Edit", substring = true).assertCountEquals(0)
        composeRule.onNodeWithText("Everyone who can see Cosmere sees these orders.").assertDoesNotExist()
    }

    @Test
    fun `a reader without the permission gets no + either`() {
        render(Cosmere.parentPage())

        composeRule.onNodeWithContentDescription("New reading order").assertDoesNotExist()
    }

    @Test
    fun `at the largest font an order can still be made, with none there yet`() {
        render(Cosmere.parentPage().forMaker(), fontScale = 2f)

        composeRule.onNodeWithContentDescription("New reading order").performClick()

        calls shouldBe ["open"]
    }

    @Test
    @Config(qualifiers = "w320dp-h3000dp")
    fun `where the two built-in buttons can't stand whole, one button opens the sheet instead`() {
        render(Cosmere.parentPage().forMaker(), fontScale = 2f)

        composeRule.onNodeWithContentDescription("New reading order").assertTouchTargetAtLeast()
        composeRule.onNodeWithText("Order: Series order").performClick()

        composeRule.onNodeWithText("No one has made an order for Cosmere yet.").assertExists()
        composeRule.onNodeWithText("New reading order").performClick()
        calls shouldBe ["open"]
    }

    @Test
    fun `when the last order goes while the sheet is open it says there are none, and makes one`() {
        render(CosmereOrders.offered.forMaker())
        openSheet()

        page = page.copy(order = page.order.copy(groups = []))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("No one has made an order for Cosmere yet.").assertExists()
        composeRule.onNodeWithText("Everyone who can see Cosmere sees these orders.").assertDoesNotExist()
        composeRule.onNodeWithText("New reading order").performClick()
        calls shouldBe ["open"]
    }

    @Test
    fun `on a sub-series page the way to a new order names the series it is for`() {
        render(Cosmere.childPage.copy(canMakeOrders = true))

        composeRule.onNodeWithContentDescription("New order for Mistborn Era 1").performClick()

        calls shouldBe ["open"]
    }

    @Test
    fun `on a sub-series page an order from above can be followed but not edited`() {
        render(CosmereOrders.eraOne().copy(canMakeOrders = true))

        composeRule.onNodeWithText("Edit").assertDoesNotExist()
        openSheet()
        composeRule.onAllNodesWithContentDescription("Edit", substring = true).assertCountEquals(0)
        composeRule.onNodeWithText("New order for Mistborn Era 1").assertExists()
    }

    @Test
    fun `an error arriving over the name dialog leaves it open, and what is typed`() {
        val bus = ErrorBus()
        val snackbars = SnackbarHostState()
        page = Cosmere.parentPage().forMaker().copy(newOrder = NewOrderUi())
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                GlobalErrorSnackbar(snackbarHostState = snackbars, errorBus = bus)
                SeriesDetailContent(page, {}, {}, {}, {}, {}, {}, hierarchy)
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("My way")

        bus.emit(TransportError.NetworkUnavailable())
        composeRule.waitForIdle()

        composeRule.onNode(hasSetTextAction()).assertTextContains("My way")
        calls.filterNot { it == "clearError" } shouldBe []
    }

    // ── A server that takes no books into an order ──────────────────────────────

    @Test
    fun `on a server too old to fill an order the + is grayed and explains`() {
        renderOnOldServer(Cosmere.parentPage())

        composeRule.onNodeWithText(NEEDS_NEWER).assertExists()
        composeRule.onNodeWithContentDescription("New reading order").assertTouchTargetAtLeast().performClick()

        composeRule.onNodeWithText("Reading order editing needs a newer server").assertExists()
        calls shouldBe []
    }

    @Test
    fun `the explanation names what the + is for, not its label`() {
        renderOnOldServer(Cosmere.parentPage(), isAdmin = true)
        composeRule.onNodeWithContentDescription("New reading order").performClick()

        composeRule
            .onNodeWithText("This server runs ListenUp 0.9.10. Reading order editing needs 0.9.21 or newer.")
            .assertExists()
        composeRule.onNodeWithText("Update ListenUp on the server to use Reading order editing.").assertExists()
    }

    @Test
    fun `the reason stands under the grayed +, not under the two orders beside it`() {
        renderOnOldServer(Cosmere.parentPage())

        assertReasonEndsUnderPlus()
    }

    @Test
    @Config(qualifiers = "w900dp-h3000dp")
    fun `where the two orders leave room beside the +, the reason stays under the +`() {
        renderOnOldServer(Cosmere.parentPage())

        assertReasonEndsUnderPlus()
    }

    @Test
    fun `at the largest font the reason is whole, and still under the +`() {
        renderOnOldServer(Cosmere.parentPage(), fontScale = 2f)

        assertReasonEndsUnderPlus()
    }

    @Test
    @Config(qualifiers = "w320dp-h3000dp")
    fun `at the largest font on a narrow phone the reason wraps, its lines ending under the +`() {
        renderOnOldServer(Cosmere.parentPage(), fontScale = 2f)

        assertReasonEndsUnderPlus()
        reasonLayout().lineCount shouldBeGreaterThanOrEqualTo 2
    }

    @Test
    fun `TalkBack hears the reason as part of the +, and only there`() {
        renderOnOldServer(Cosmere.parentPage())

        val plus = composeRule.onNodeWithContentDescription("New reading order")
        plus.assert(hasStateDescription(NEEDS_NEWER))
        plus.fetchSemanticsNode().config[SemanticsActions.OnClick].label shouldBe "learn more"
        composeRule
            .onNodeWithText(NEEDS_NEWER)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
    }

    @Test
    fun `a + that works says nothing about the server`() {
        render(Cosmere.parentPage().forMaker())

        composeRule
            .onNodeWithContentDescription("New reading order")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        composeRule.onNodeWithText(NEEDS_NEWER).assertDoesNotExist()
    }

    private fun reasonLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText(NEEDS_NEWER).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            val _ = it(results)
        }
        return results.single()
    }

    private fun assertReasonEndsUnderPlus() {
        val plus = composeRule.onNodeWithContentDescription("New reading order").getUnclippedBoundsInRoot()
        val reason = composeRule.onNodeWithText(NEEDS_NEWER).getUnclippedBoundsInRoot()
        reason.top shouldBeGreaterThanOrEqualTo plus.bottom
        reason.left shouldBeGreaterThanOrEqualTo 0.dp
        abs((reason.right - plus.right).value) shouldBeLessThan 1f
        val layout = reasonLayout()
        layout.didOverflowHeight shouldBe false
        layout.getLineEnd(layout.lineCount - 1) shouldBe NEEDS_NEWER.length
        repeat(layout.lineCount) { line ->
            abs(layout.getLineRight(line) - layout.multiParagraph.width) shouldBeLessThan 2f
        }
    }

    @Test
    fun `on a server too old to fill an order the sheet's button is grayed and explains`() {
        renderOnOldServer(CosmereOrders.offered)
        openSheet()

        composeRule.onNodeWithText(NEEDS_NEWER, useUnmergedTree = true).assertExists()
        composeRule.onNode(hasClickAction() and hasText("New reading order")).performClick()

        composeRule.onNodeWithText("Reading order editing needs a newer server").assertExists()
        composeRule.onNodeWithText("Reading orders").assertExists()
        calls shouldBe []
    }

    private fun renderOnOldServer(
        state: SeriesDetailUiState.Ready,
        isAdmin: Boolean = false,
        fontScale: Float = 1f,
    ) {
        val tooOld = FeatureAvailability.NeedsNewerServer("0.9.21", "0.9.10", isAdmin)
        page = state.forMaker().copy(makingOrders = tooOld)
        composeRule.setOptionContent {
            ListenUpTheme(dynamicColor = false) {
                AtFontScale(fontScale) { SeriesDetailContent(page, {}, {}, {}, {}, {}, {}, hierarchy) }
            }
        }
    }

    // ── Edit ────────────────────────────────────────────────────────────────────

    @Test
    fun `the order showing has Edit on its line for whoever may change it`() {
        render(CosmereOrders.ultimate.forMaker())

        composeRule.onNode(hasClickAction() and hasContentDescription("Edit Ultimate Read Order")).performClick()

        calls shouldBe ["edit:ultimate"]
    }

    @Test
    fun `in the sheet only the orders this reader may change have Edit`() {
        render(CosmereOrders.offered.forMaker())
        openSheet()

        composeRule.onNodeWithContentDescription("Edit In-world chronology").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Edit Ultimate Read Order").assertTouchTargetAtLeast().performClick()
        composeRule.waitForIdle()

        calls shouldBe ["edit:ultimate"]
        composeRule.onNodeWithText("Reading orders").assertDoesNotExist()
    }

    // ── The name dialog ─────────────────────────────────────────────────────────

    @Test
    fun `the dialog creates an order with the name as typed, once there is one`() {
        render(Cosmere.parentPage().forMaker().copy(newOrder = NewOrderUi()))

        composeRule
            .onNodeWithText(
                "Books can come from Cosmere and its sub-series. Everyone who can see Cosmere can choose this order.",
            ).assertExists()
        composeRule.onNodeWithText("Create").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction() and hasText("Name")).performTextInput("My way")
        composeRule.onNodeWithText("Create").assertIsEnabled().performClick()

        calls.last() shouldBe "create:My way"
    }

    @Test
    fun `a series without sub-series has the shorter note`() {
        render(Cosmere.childPage.copy(canMakeOrders = true, newOrder = NewOrderUi()))

        composeRule.onNodeWithText("Everyone who can see Mistborn Era 1 can choose this order.").assertExists()
    }

    @Test
    fun `a refused name keeps the dialog and what was typed, and typing clears the reason`() {
        render(Cosmere.parentPage().forMaker().copy(newOrder = NewOrderUi()))
        composeRule.onNode(hasSetTextAction()).performTextInput("Taken")

        page = page.copy(newOrder = NewOrderUi(nameError = ReadingOrderError.NameAlreadyExists()))
        composeRule.waitForIdle()

        composeRule
            .onNodeWithText("This series already has a reading order with that name.", useUnmergedTree = true)
            .assertExists()
        composeRule.onNode(hasSetTextAction() and hasText("Taken")).assertExists()
        calls.clear()
        composeRule.onNode(hasSetTextAction()).performTextInput("!")
        composeRule.waitForIdle()
        calls shouldBe ["clearError"]
    }

    @Test
    fun `while the order is being made the buttons are off`() {
        render(Cosmere.parentPage().forMaker().copy(newOrder = NewOrderUi(isCreating = true)))

        composeRule.onNodeWithText("Cancel").assertIsNotEnabled()
        composeRule.onNodeWithText("Create").assertDoesNotExist()
    }

    @Test
    fun `Cancel closes the dialog`() {
        render(Cosmere.parentPage().forMaker().copy(newOrder = NewOrderUi()))

        composeRule.onNodeWithText("Cancel").performClick()

        calls shouldBe ["dismiss"]
    }

    // ── New books ───────────────────────────────────────────────────────────────

    @Test
    fun `new books outside the order are pointed out to its maker, with the way to add them`() {
        render(CosmereOrders.ultimate.forMaker().copy(nudge = NewBooksNudgeUi("ultimate", "Cosmere", 2)))

        composeRule.onNodeWithText("2 new books in Cosmere aren't in this order").assertExists()
        composeRule.onNodeWithText("Add them").assertTouchTargetAtLeast().performClick()

        calls shouldBe ["edit:ultimate"]
    }

    @Test
    fun `one new book is one`() {
        render(CosmereOrders.ultimate.forMaker().copy(nudge = NewBooksNudgeUi("ultimate", "Cosmere", 1)))

        composeRule.onNodeWithText("1 new book in Cosmere isn't in this order").assertExists()
        composeRule.onNodeWithText("Add it").assertExists()
    }

    // ── Layout ──────────────────────────────────────────────────────────────────

    @Test
    fun `an order's rows are one joined group`() {
        render(CosmereOrders.ultimate)

        val rows =
            ["Elantris", "The Final Empire", "The Hero of Ages"].map { title ->
                composeRule
                    .onNode(hasClickAction() and hasText(title) and !hasText("Continue", substring = true))
                    .getUnclippedBoundsInRoot()
            }
        rows.zipWithNext { above, below -> below.top - above.bottom }.forEach { gap ->
            (gap > 0.dp && gap <= 3.dp) shouldBe true
        }
    }

    @Test
    fun `beside a very long order name Series and Publication keep room around their labels`() {
        val name = "The Complete Cosmere Reading Order, Including Every Novella"
        val order = CosmereOrders.ultimate.order
        render(
            CosmereOrders.ultimate.copy(
                order =
                    order.copy(
                        groups = order.groups.map { it.copy(options = [CosmereOrders.option("ultimate", name)]) },
                    ),
            ),
        )

        ["Series order" to "Series", "Publication order" to "Publication"].forEach { [button, label] ->
            val outer = composeRule.onNode(isToggleable() and hasContentDescription(button)).getUnclippedBoundsInRoot()
            val text =
                composeRule
                    .onNode(hasText(label) and !isToggleable() and !isHeading(), useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
            text.left - outer.left shouldBeGreaterThanOrEqualTo 11.5.dp
            outer.right - text.right shouldBeGreaterThanOrEqualTo 11.5.dp
        }
        val button = composeRule.onNode(isToggleable() and hasText(name)).getUnclippedBoundsInRoot()
        val itsName =
            composeRule.onNode(hasText(name) and !isToggleable(), useUnmergedTree = true).getUnclippedBoundsInRoot()
        itsName.left - button.left shouldBeGreaterThanOrEqualTo 11.5.dp
    }

    @Test
    fun `on a phone the note about new books keeps its button beside it`() {
        render(CosmereOrders.ultimate.forMaker().copy(nudge = NewBooksNudgeUi("ultimate", "Cosmere", 2)))

        val note =
            composeRule.onNodeWithText("2 new books in Cosmere aren't in this order").getUnclippedBoundsInRoot()
        val button = composeRule.onNodeWithText("Add them").getUnclippedBoundsInRoot()
        button.top shouldBeLessThan note.bottom
        button.left shouldBeGreaterThanOrEqualTo note.right
    }

    @Test
    fun `the joined rows keep their distance from the line above them`() {
        render(CosmereOrders.ultimate)

        val line = composeRule.onNodeWithText("By Simon · 3 of 4 books").getUnclippedBoundsInRoot()
        val first =
            composeRule
                .onNode(hasClickAction() and hasText("Elantris") and hasText("Elantris · Finished"))
                .getUnclippedBoundsInRoot()
        first.top - line.bottom shouldBeGreaterThanOrEqualTo 8.dp
    }
}
