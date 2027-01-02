package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.domain.history.HistoryPlace
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val PART = "Part One: The Harbour"

/** How a place in a book is written and spoken: by its chapter's number, by a part's name, or by the book's own time. */
@RunWith(RobolectricTestRunner::class)
class HistoryPlaceTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val inMergedTrack = HistoryPlace("orbit", null, PART, inChapterMs = 246_000L, bookMs = 956_000L)

    private fun assertWords(
        place: HistoryPlace,
        written: String,
        spoken: String,
    ) {
        composeRule.setContent {
            MaterialTheme {
                Text("w ${placeText(place)}")
                Text("s ${playFromLabel(place)}")
            }
        }
        composeRule.onNodeWithText("w $written").assertExists()
        composeRule.onNodeWithText("s $spoken").assertExists()
    }

    @Test
    fun `a chapter goes by its number`() = assertWords(place(3, "12:20"), "Ch\u00A03 · 12:20", "Play from chapter 3, 12 minutes 20 seconds")

    @Test
    fun `a chapter shown as its part's header goes by its name`() =
        assertWords(inMergedTrack, "$PART · 4:06", "Play from $PART, 4 minutes 6 seconds")

    @Test
    fun `the start of one is said to be its beginning`() =
        assertWords(inMergedTrack.copy(inChapterMs = 0L), "$PART · 0:00", "Play from the beginning of $PART")

    @Test
    fun `a book without chapters goes by its own time`() {
        val nowhere = place(null, "1:30:30")
        assertWords(nowhere, "1:30:30", "Play from 1 hour 30 minutes 30 seconds")
    }

    @Test
    fun `a message says the same as the page`() =
        runTest {
            placeMessage(inMergedTrack) shouldBe "$PART · 4:06"
            placeMessage(place(3, "12:20")) shouldBe "Ch\u00A03 · 12:20"
        }
}
