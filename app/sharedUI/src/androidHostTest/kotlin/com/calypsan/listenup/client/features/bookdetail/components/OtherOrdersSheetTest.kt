package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.testing.LARGEST_FONT_SCALE
import com.calypsan.listenup.client.testing.assertNoMidWordBreaks
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction

/** The list behind Book Detail's quiet line: every order that holds the book and isn't followed for it. */
@Config(qualifiers = "w400dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Native graphics: the large-text check needs real glyph widths.
@RunWith(RobolectricTestRunner::class)
class OtherOrdersSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val chronology =
        BookOrderRow("o1", "In-world chronology", makerName = "Jess", number = 9, total = 18, seriesId = "cosmere", seriesName = "Cosmere")
    private val newcomers = chronology.copy(orderId = "o2", orderName = "Cosmere for newcomers", makerName = "Theo", number = 3, total = 8)
    private val novellas =
        chronology
            .copy(
                orderId = "o3",
                orderName = "Mistborn with novellas",
                number = 5,
                total = 10,
                seriesId = "mistborn",
                seriesName = "Mistborn",
            )
    private val opened = mutableListOf<BookOrderRow>()

    private fun render(vararg orders: BookOrderRow) =
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                OtherOrdersSheet(orders = orders.toList(), onOpen = { opened += it }, onDismiss = {})
            }
        }

    private fun row(vararg parts: String) =
        composeRule.onNode(parts.map { hasText(it) }.fold(hasClickAction()) { all, part -> all and part })

    @Test
    fun `orders are listed under the series each was made for`() {
        render(chronology, newcomers, novellas)

        composeRule.onNodeWithText("Reading orders").assertExists()
        composeRule.onAllNodes(isHeading() and hasText("Made for", substring = true)).assertCountEquals(2)
        composeRule.onAllNodesWithText("Made for Cosmere").assertCountEquals(1)
        row("Cosmere for newcomers", "Book 3 of 8 · by Theo").assertExists()
        row("Mistborn with novellas", "Book 5 of 10 · by Jess").assertExists()
    }

    @Test
    fun `an order by someone not synced yet has only the book's place`() {
        render(chronology.copy(makerName = null))

        row("In-world chronology", "Book 9 of 18").assertExists()
    }

    @Test
    fun `an order that holds parts of the book names them where the place stands`() {
        val parts = ["The Ferry", "Lucky Tom"]
        render(chronology.copy(parts = parts), newcomers.copy(parts = parts, makerName = null))

        row("In-world chronology", "The Ferry and Lucky Tom · by Jess").assertExists()
        row("Cosmere for newcomers", "The Ferry and Lucky Tom").assertExists()
    }

    @Test
    fun `only an order followed on another series says so`() {
        render(chronology.copy(followingOn = "The Stormlight Archive"), newcomers)

        row("In-world chronology", "Following on The Stormlight Archive").assertExists()
        composeRule.onAllNodesWithText("Following on", substring = true).assertCountEquals(1)
    }

    @Test
    fun `tapping an order opens it`() {
        render(chronology, novellas)

        row("Mistborn with novellas").assertTouchTargetAtLeast().performClick()

        opened shouldBe [novellas]
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a wide window lists the orders in a dialog`() {
        render(chronology)

        composeRule.onNodeWithContentDescription("Close").assertExists()
        row("In-world chronology").performClick()

        opened shouldBe [chronology]
    }

    @Test
    fun `at the largest text a long name wraps between words and is drawn whole`() {
        // The sheet is a window of its own, which takes its font scale from the device.
        RuntimeEnvironment.setFontScale(LARGEST_FONT_SCALE)
        val name = "The complete Cosmere, publication-faithful, with every novella and short story"
        render(chronology.copy(orderName = name, followingOn = "The Stormlight Archive"))

        for (text in [name, "Book 9 of 18 · by Jess", "Following on The Stormlight Archive"]) {
            composeRule.onNodeWithText(text, useUnmergedTree = true).assertNoMidWordBreaks().assertNotClipped()
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `closing the list leaves focus on the line that opened it`() {
        var isOpen by mutableStateOf(false)
        lateinit var inputMode: InputModeManager
        composeRule.setContent {
            inputMode = LocalInputModeManager.current
            ListenUpTheme(dynamicColor = false) {
                BookOrderLines(
                    lines = [],
                    others = [chronology],
                    onSeriesClick = {},
                    onOpenOthers = { isOpen = true },
                    centered = false,
                )
                if (isOpen) OtherOrdersSheet(orders = [chronology], onOpen = {}, onDismiss = { isOpen = false })
            }
        }
        val line = composeRule.onNodeWithText("In 1 reading order")
        // A button takes focus from a keyboard, not from touch.
        composeRule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        line.requestFocus().assertIsFocused()
        line.performSemanticsAction(SemanticsActions.OnClick)

        composeRule.onNodeWithContentDescription("Close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Made for Cosmere").assertDoesNotExist()
        line.assertIsFocused()
    }
}
