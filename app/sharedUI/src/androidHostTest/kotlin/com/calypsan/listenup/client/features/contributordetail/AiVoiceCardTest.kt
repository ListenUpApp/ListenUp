package com.calypsan.listenup.client.features.contributordetail

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.presentation.contributordetail.AiVoiceOffer
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The card on the page of an AI voice stored as a contributor: it changes books only after a yes. */
@RunWith(RobolectricTestRunner::class)
class AiVoiceCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var marked = 0

    private fun show(offer: AiVoiceOffer) =
        composeRule.setContent {
            MaterialTheme { AiVoiceCard(offer = offer, onMark = { marked++ }) }
        }

    @Test
    fun `it asks before it marks the books`() {
        show(AiVoiceOffer(books = 6, isMarking = false))

        composeRule.onNodeWithText("Mark 6 books", substring = true).performClick()
        marked shouldBe 0

        composeRule
            .onNode(hasText("Mark 6 books") and hasAnyAncestor(isDialog()) and hasClickAction())
            .performClick()
        marked shouldBe 1
    }

    @Test
    fun `Cancel changes nothing`() {
        show(AiVoiceOffer(books = 6, isMarking = false))

        composeRule.onNodeWithText("Mark 6 books", substring = true).performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        marked shouldBe 0
        composeRule.onNode(isDialog()).assertDoesNotExist()
    }

    @Test
    fun `one book is counted as one`() {
        show(AiVoiceOffer(books = 1, isMarking = false))
        composeRule.onNodeWithText("Mark 1 book", substring = true).assertExists()
        composeRule.onNodeWithText("Mark 1 books", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the button waits while the books are being marked`() {
        show(AiVoiceOffer(books = 6, isMarking = true))
        composeRule.onNodeWithText("Mark 6 books", substring = true).assertIsNotEnabled()
    }
}
