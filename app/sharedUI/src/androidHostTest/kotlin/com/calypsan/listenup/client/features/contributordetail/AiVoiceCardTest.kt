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
        show(AiVoiceOffer(isMarking = false))

        composeRule.onNodeWithText(MARK_ALL).performClick()
        marked shouldBe 0

        composeRule
            .onNode(hasText(MARK_ALL) and hasAnyAncestor(isDialog()) and hasClickAction())
            .performClick()
        marked shouldBe 1
    }

    @Test
    fun `Cancel changes nothing`() {
        show(AiVoiceOffer(isMarking = false))

        composeRule.onNodeWithText(MARK_ALL).performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        marked shouldBe 0
        composeRule.onNode(isDialog()).assertDoesNotExist()
    }

    @Test
    fun `the button waits while the books are being marked`() {
        show(AiVoiceOffer(isMarking = true))
        composeRule.onNodeWithText(MARK_ALL).assertIsNotEnabled()
    }

    private companion object {
        const val MARK_ALL = "Mark all as narrated by AI"
    }
}
