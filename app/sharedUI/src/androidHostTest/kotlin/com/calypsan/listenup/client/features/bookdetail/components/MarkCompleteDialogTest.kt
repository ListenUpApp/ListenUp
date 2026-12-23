package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import kotlinx.datetime.FixedOffsetTimeZone
import kotlinx.datetime.UtcOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

/**
 * "Mark as finished" asks for the days, and confirming without touching them claims no start day —
 * the reader picked none, so the server keeps the start it already knows — and finishes now.
 *
 * JUnit4 + Robolectric, consistent with the other Book Detail component tests in this lane.
 */
@RunWith(RobolectricTestRunner::class)
class MarkCompleteDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val pacific = FixedOffsetTimeZone(UtcOffset(hours = -7))
    private val nowMs = Instant.parse("2026-09-30T03:00:00Z").toEpochMilliseconds()

    @Test
    fun `confirming untouched dates sends no start and finishes now`() {
        val startedAtMs = Instant.parse("2026-09-02T18:00:00Z").toEpochMilliseconds()
        var confirmed: Pair<Long?, Long>? = null
        composeRule.setContent {
            MarkCompleteDialog(
                startedAtMs = startedAtMs,
                onConfirm = { start, finish -> confirmed = start to finish },
                onDismiss = {},
                nowMs = nowMs,
                timeZone = pacific,
            )
        }

        composeRule.onNode(hasText("Mark as finished") and hasClickAction()).performClick()

        assertEquals(null to nowMs, confirmed)
    }

    @Test
    fun `the form names both days it is asking for`() {
        composeRule.setContent {
            MarkCompleteDialog(
                startedAtMs = null,
                onConfirm = { _, _ -> },
                onDismiss = {},
                nowMs = nowMs,
                timeZone = pacific,
            )
        }

        composeRule.onNodeWithText("Started").assertExists()
        composeRule.onNodeWithText("Finished").assertExists()
    }

    @Test
    fun `days the server can't keep are grayed with their reasons, and the book can still be marked`() {
        var confirmed = false
        composeRule.setContent {
            MarkCompleteDialog(
                startedAtMs = null,
                onConfirm = { _, _ -> confirmed = true },
                onDismiss = {},
                startDay = needs("0.9.7"),
                finishDay = needs("0.9.4"),
                nowMs = nowMs,
                timeZone = pacific,
            )
        }

        composeRule.onNodeWithText("Needs ListenUp server 0.9.7 or newer").assertExists()
        composeRule.onNodeWithText("Needs ListenUp server 0.9.4 or newer").performClick()
        composeRule.onNodeWithText("Finish day needs a newer server").assertExists()
        composeRule.onNodeWithText("OK").performClick()

        composeRule.onNode(hasText("Mark as finished") and hasClickAction()).performClick()
        assertEquals(true, confirmed)
    }

    private fun needs(version: String) = FeatureAvailability.NeedsNewerServer(version, serverVersion = "0.9.1", isAdmin = false)
}
