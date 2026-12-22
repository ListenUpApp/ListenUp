package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Where a row of cards stands when others arrive in front of it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class BrowseCarouselTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var cards by mutableStateOf(List(8) { "Card $it" })

    private val restoration = StateRestorationTester(composeRule)

    private fun render() =
        restoration.setContent {
            Box(Modifier.width(400.dp)) {
                BrowseCarousel(
                    items = cards,
                    itemWidth = 150.dp,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    key = { it },
                ) { Text(it, Modifier.size(150.dp)) }
            }
        }

    private fun arriveInFront() {
        composeRule.runOnIdle { cards = ["First new", "Second new"] + cards }
        composeRule.waitForIdle()
    }

    private fun leftOf(card: String) =
        composeRule
            .onNodeWithText(card)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .left

    @Test
    fun `cards that arrive in front of a row at its start are shown`() {
        render()
        arriveInFront()

        leftOf("First new") shouldBe 16.dp
    }

    @Test
    fun `a row the reader has scrolled stays with the card it showed`() {
        render()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        val before = leftOf("Card 3")
        arriveInFront()

        leftOf("Card 3") shouldBe before
    }

    @Test
    fun `a scrolled row is where it was after the page is rebuilt`() {
        render()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        val before = leftOf("Card 3")
        restoration.emulateSavedInstanceStateRestore()

        leftOf("Card 3") shouldBe before
    }
}
