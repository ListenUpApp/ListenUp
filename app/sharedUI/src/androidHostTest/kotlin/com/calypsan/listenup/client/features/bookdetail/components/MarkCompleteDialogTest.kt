package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import com.calypsan.listenup.client.testing.setOptionContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import org.robolectric.annotation.Config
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
        composeRule.setOptionContent {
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
        composeRule.setOptionContent {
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
        composeRule.setOptionContent {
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

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h480dp", fontScale = 2f)
    fun `at the largest text on a small phone, all of the form can be reached`() = assertAllReachable()

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h320dp", fontScale = 2f)
    fun `at the largest text in a window as low as a phone on its side, all of the form can be reached`() = assertAllReachable()

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h568dp", fontScale = 2f)
    fun `at the largest text on a small phone, a day is shown in full`() {
        composeRule.setOptionContent {
            MarkCompleteDialog(
                startedAtMs = Instant.parse("2026-12-01T20:00:00Z").toEpochMilliseconds(),
                onConfirm = { _, _ -> },
                onDismiss = {},
                nowMs = Instant.parse("2026-12-24T03:00:00Z").toEpochMilliseconds(),
                timeZone = pacific,
            )
        }
        val day = composeRule.onNodeWithText("December 23, 2026").fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = checkNotNull(day.config[SemanticsActions.GetTextLayoutResult].action).invoke(layouts)

        val text = layouts.single()
        val widest = (0 until text.lineCount).maxOf { text.getLineRight(it) }
        // The field's own padding and its calendar icon take the rest of the width.
        val room = day.size.width - with(composeRule.density) { 64.dp.toPx() }
        assertTrue("the day is $widest wide, in room for $room", widest <= room)
    }

    private fun assertAllReachable() {
        composeRule.setOptionContent {
            MarkCompleteDialog(
                startedAtMs = null,
                onConfirm = { _, _ -> },
                onDismiss = {},
                startDay = needs("0.9.7"),
                finishDay = needs("0.9.4"),
                nowMs = nowMs,
                timeZone = pacific,
            )
        }
        composeRule.onNodeWithText("Needs ListenUp server 0.9.4 or newer").performScrollTo()
        composeRule.onNodeWithText("Needs ListenUp server 0.9.4 or newer").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    private fun needs(version: String) = FeatureAvailability.NeedsNewerServer(version, serverVersion = "0.9.1", isAdmin = false)
}
