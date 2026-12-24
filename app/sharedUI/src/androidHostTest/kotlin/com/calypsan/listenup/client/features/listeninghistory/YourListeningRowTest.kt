package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The book page's row: what the listening adds up to, and the way to it. */
@RunWith(RobolectricTestRunner::class)
class YourListeningRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var opened = false

    private fun show(totals: ListeningTotals) =
        composeRule.setContent { MaterialTheme { YourListeningRow(totals, onClick = { opened = true }) } }

    @Test
    fun `it adds the listening up and opens it`() {
        show(ListeningTotals(sittings = 14, listenedMs = (7 * 60 + 55) * 60_000L))
        composeRule
            .onNode(hasText("Your listening") and hasText("14 sittings · 7h 55m") and hasClickAction())
            .assertTouchTargetAtLeast()
            .performClick()
        opened shouldBe true
    }

    @Test
    fun `one sitting is one`() {
        show(ListeningTotals(sittings = 1, listenedMs = 60 * 60_000L))
        composeRule.onNode(hasText("1 sitting · 1h")).assertExists()
    }
}
