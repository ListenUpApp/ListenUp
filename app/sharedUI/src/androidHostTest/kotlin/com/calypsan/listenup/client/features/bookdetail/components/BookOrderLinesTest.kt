package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.Windows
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
import androidx.compose.ui.test.performClick

/** The book's place in each followed reading order, and the quiet line that counts the others. */
@Config(qualifiers = Windows.PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Native graphics: the large-text checks need real glyph widths.
@RunWith(RobolectricTestRunner::class)
class BookOrderLinesTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var opens = 0

    private val followed = BookOrderLine("o1", "Ultimate Read Order", number = 4, total = 12, seriesId = "cosmere")

    private fun others(count: Int) =
        List(count) { i ->
            BookOrderRow("other$i", "Order $i", makerName = "Jess", number = 1, total = 8, seriesId = "s", seriesName = "S")
        }

    private fun render(
        lines: List<BookOrderLine> = [],
        others: Int = 0,
        centered: Boolean = true,
        fontScale: Float = 1f,
    ) = composeRule.setContent {
        MaterialTheme {
            AtFontScale(fontScale) {
                Box(Modifier.width(360.dp)) {
                    BookOrderLines(
                        lines = lines,
                        others = others(others),
                        onSeriesClick = {},
                        onOpenOthers = { opens++ },
                        centered = centered,
                    )
                }
            }
        }
    }

    @Test
    fun `under a followed line the rest are counted as Also in`() {
        render([followed], others = 1)
        composeRule.onNodeWithText("Also in 1 reading order").assertExists()
    }

    @Test
    fun `with no followed line the count stands alone, without Also`() {
        render(others = 2)
        composeRule.onNodeWithText("In 2 reading orders").assertExists()
    }

    @Test
    fun `one order the reader does not follow is In 1 reading order`() {
        render(others = 1)
        composeRule.onNodeWithText("In 1 reading order").assertExists()
    }

    @Test
    fun `followed orders alone have no quiet line`() {
        render([followed])
        composeRule.onNodeWithText("reading order", substring = true).assertDoesNotExist()
    }

    @Test
    fun `an order that holds parts of the book names them, two at most`() {
        val tales = followed.copy(orderName = "Winter, in order")
        val names = ["The Ferry", "Lucky Tom", "Old Snow", "The Last Sledge"]
        render(names.indices.map { tales.copy(orderId = "o$it", parts = names.take(it + 1)) })

        for (line in ["The Ferry", "The Ferry and Lucky Tom", "The Ferry, Lucky Tom and 1 more", "The Ferry, Lucky Tom and 2 more"]) {
            composeRule.onNodeWithText("$line in Winter, in order").assertExists()
        }
        composeRule.onNodeWithText("Book 4", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a followed line is a full-size target`() {
        render([followed])
        composeRule
            .onNodeWithText("Book 4 of 12 in Ultimate Read Order")
            .assertHasClickAction()
            .assertTouchTargetAtLeast()
    }

    @Test
    fun `the quiet line is a full-size target that opens the list`() {
        render([followed], others = 2)
        composeRule.onNodeWithText("Also in 2 reading orders").assertTouchTargetAtLeast().performClick()
        composeRule.runOnIdle { opens shouldBe 1 }
    }

    @Test
    fun `under a phone's title the lines are centred`() {
        render([followed], centered = true)
        val line = composeRule.onNodeWithText("Book 4 of 12 in Ultimate Read Order").getUnclippedBoundsInRoot()
        ((line.left + line.right) / 2f).value.toInt() shouldBe 180
    }

    @Test
    fun `beside a tablet's cover the lines start at the edge`() {
        render([followed], centered = false)
        composeRule.onNodeWithText("Book 4 of 12 in Ultimate Read Order").getUnclippedBoundsInRoot().left shouldBe 0.dp
    }

    @Test
    fun `at the largest text, centred, a long name wraps between words and is drawn whole`() {
        assertLargestTextReads(centered = true)
    }

    @Test
    fun `at the largest text, start-aligned, a long name wraps between words and is drawn whole`() {
        assertLargestTextReads(centered = false)
    }

    private fun assertLargestTextReads(centered: Boolean) {
        val long = followed.copy(orderName = "The complete Cosmere with every novella and short story")
        render([long], others = 9, centered = centered, fontScale = 2f)
        for (text in ["Book 4 of 12 in ${long.orderName}", "Also in 9 reading orders"]) {
            composeRule.onNodeWithText(text, useUnmergedTree = true).assertNoMidWordBreaks().assertNotClipped()
        }
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(2)
    }
}
