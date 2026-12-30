package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.assertNoMidWordBreaks
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "en-rGB-w390dp-h844dp-xhdpi"
private const val TABLET = "en-rGB-w1280dp-h900dp-mdpi"

/** How this phone writes "pm": after a narrow no-break space. */
private const val PM = "\u202Fpm"

/** The listening history as it is seen, heard and pressed. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
@RunWith(RobolectricTestRunner::class)
class ListeningHistoryContentTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = HistoryCalls()

    @Before
    fun readTimesAsDrawn() {
        useTwelveHourClock()
    }

    private var state by mutableStateOf<ListeningHistoryUiState>(ListeningHistoryUiState.Loading)

    private fun show(
        shown: ListeningHistoryUiState,
        isOneBook: Boolean = false,
        fontScale: Float = 1f,
    ) {
        state = shown
        // A sheet is a window of its own, which takes its text size from the device.
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            AtFontScale(fontScale) {
                ListenUpTheme(darkTheme = false, dynamicColor = false) {
                    ListeningHistoryContent(state = state, isOneBook = isOneBook, actions = calls.actions)
                }
            }
        }
    }

    private val list get() = composeRule.onNode(hasScrollToIndexAction())

    private val thumb get() = composeRule.onNodeWithContentDescription("Scroll through your history")

    // The list

    @Test
    fun `days are named, and their totals spoken in full`() {
        show(ready())
        composeRule.onNodeWithText("Listening history").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Today, 1 hour 2 minutes").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Yesterday, 31 minutes").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Tuesday 15 December, 1 hour 46 minutes").assertIsDisplayed()
    }

    @Test
    fun `a row says the book, the time and how long, and opens the sitting`() {
        show(ready())
        composeRule
            .onNodeWithContentDescription("The Long Orbit, 9:41–10:38$PM, 47 minutes listened. Open details")
            .assertTouchTargetAtLeast()
            .performClick()
        calls.made shouldBe ["open tue-evening"]
    }

    @Test
    fun `an ordinary row draws its facts on two lines`() {
        show(ready())
        composeRule.onNodeWithText("9:41–10:38$PM · 1.5× · on iPad", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Ch\u00A012 · 4:02 → Ch\u00A014 · 0:31".noBreaks(), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a sitting on two devices names both, and a book without chapters its clock`() {
        show(ready(oddDays))
        composeRule.onNodeWithText("7:05–7:47$PM · on iPhone, then iPad", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("1:30:30 → 2:08:30".noBreaks(), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `an import has a start alone`() {
        show(ready(oddDays))
        list.performScrollToNode(hasContentDescription("7:30$PM", substring = true))
        composeRule.onNodeWithText("7:30$PM · Imported", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a book that is gone is named so and can't be opened`() {
        show(ready(oddDays))
        composeRule
            .onNodeWithContentDescription("A book no longer in your library, 5:40–6:14$PM, 34 minutes")
            .assertHasNoClickAction()
        composeRule.onNodeWithText("5:40–6:14$PM", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `brief plays unfold in place, stay unfolded over a restore, and open`() {
        val restoration = StateRestorationTester(composeRule)
        state = ready(oddDays)
        restoration.setContent {
            ListenUpTheme(darkTheme = false, dynamicColor = false) {
                ListeningHistoryContent(state = state, isOneBook = false, actions = calls.actions)
            }
        }
        composeRule.onAllNodesWithContentDescription("14 seconds", substring = true).assertCountEquals(0)

        composeRule.onNodeWithText("3 brief plays").assertTouchTargetAtLeast().performClick()
        restoration.emulateSavedInstanceStateRestore()

        composeRule.onNode(hasText("3 brief plays") and hasStateDescription("Expanded")).assertExists()
        composeRule.onNodeWithContentDescription("The Long Orbit, 8:58$PM, 14 seconds. Open details").performClick()
        calls.made shouldBe ["open brief-1"]
    }

    @Test
    fun `one book's history leads with the time, under the book's totals`() {
        show(ready(), isOneBook = true)
        composeRule.onNodeWithText("Your listening").assertIsDisplayed()
        composeRule.onNodeWithText("The Long Orbit · 7 sittings · 3h 54m").assertIsDisplayed()
        composeRule.onNodeWithText("9:41–10:38$PM", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("1.5× · on iPad", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a title too long for its line gives way to the totals after it`() {
        show(ready(), isOneBook = true)
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText("The Long Orbit · 7 sittings · 3h 54m")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(layouts) }

        layouts.single().layoutInput.overflow shouldBe TextOverflow.MiddleEllipsis
    }

    // A long history

    @Test
    fun `it opens at the day it was asked to, clear of the month's marker`() {
        show(ready(manyDays(60), openDay = "2026-11-24"))
        val marker = composeRule.onNodeWithText("November 2026").assertIsDisplayed().getUnclippedBoundsInRoot()
        val day = composeRule.onNodeWithContentDescription("Tuesday 24 November", substring = true).getUnclippedBoundsInRoot()
        day.top shouldBeGreaterThanOrEqualTo marker.bottom - 1.dp
        day.top shouldBeLessThanOrEqualTo marker.bottom + 8.dp
    }

    @Test
    fun `a year back is another year, and its days say so`() {
        show(ready(manyDays(400), openDay = "2025-12-14"))
        composeRule.onNodeWithContentDescription("Sunday 14 December 2025", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a screen reader moves the thumb a month at a time`() {
        show(ready(manyDays(1_500)))
        thumb.assertExists().performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(2f) }
        composeRule.onNodeWithText("October 2026").assertIsDisplayed()
        thumb.fetchSemanticsNode().config[SemanticsProperties.StateDescription] shouldBe "October 2026"
        thumb.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current shouldBe 2f
    }

    @Test
    fun `a history within one month has no thumb`() {
        show(ready())
        composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test
    fun `days that arrive above leave the reader where they were`() {
        val days = manyDays(60)
        show(ready(days.drop(1), openDay = "2026-12-01"))
        val label = "Tuesday 1 December, 1 hour 16 minutes"
        val before = composeRule.onNodeWithContentDescription(label).getUnclippedBoundsInRoot().top
        state = ready(days, openDay = "2026-12-01")
        composeRule.onNodeWithContentDescription(label).getUnclippedBoundsInRoot().top shouldBe before
    }

    // The opened sitting

    @Test
    fun `the sheet tells the sitting's story`() {
        show(ready(opened = tuesdayDetail))
        composeRule
            .onNodeWithContentDescription("Tuesday, 9:41–10:38$PM, 47 minutes listened, 1.5×", substring = true, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText("Paused 6 min", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Skipped to Ch\u00A013\u00A0·\u00A00:00", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("from Ch\u00A012 · 35:32 · 10:08$PM", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `each place says where it plays from`() {
        show(ready(opened = tuesdayDetail))
        [
            "Play from chapter 12, 4 minutes 2 seconds",
            "Play from chapter 12, 31 minutes 2 seconds",
            "Play from chapter 13, the beginning",
            "Play from chapter 13, 21 minutes",
            "Play from chapter 14, 31 seconds",
        ].forEach { composeRule.onNodeWithContentDescription(it).assertTouchTargetAtLeast().assertHasClickAction() }
    }

    @Test
    fun `playing from a place closes the sheet, so the way back is in sight`() {
        show(ready(opened = tuesdayDetail))
        composeRule.onNodeWithText("Play from where you stopped").performScrollTo().performClick()
        calls.made shouldBe ["play 14 31000", "close"]
    }

    @Test
    fun `it plays from the start, and opens the book's whole history`() {
        show(ready(opened = tuesdayDetail))
        composeRule.onNodeWithText("Play from where you started").performScrollTo().performClick()
        composeRule.onNodeWithText("All listening for this book").performScrollTo().performClick()
        calls.made shouldBe ["play 12 242000", "close", "book long-orbit"]
    }

    @Test
    fun `a book's own history doesn't offer itself`() {
        show(ready(opened = tuesdayDetail), isOneBook = true)
        composeRule.onAllNodesWithText("All listening for this book").assertCountEquals(0)
    }

    @Test
    fun `a held book says why it can't be played`() {
        show(ready(oddDays, opened = heldDetail))
        composeRule
            .onNodeWithText("This book is waiting for an admin's review, so it can't be played.")
            .assertExists()
        composeRule.onAllNodes(hasContentDescription("Play from", substring = true) and hasClickAction()).assertCountEquals(0)
        composeRule.onAllNodesWithText("Play from where you stopped").assertCountEquals(0)
        composeRule.onNodeWithText("All listening for this book").assertExists()
    }

    // Two panes

    @Test
    @Config(qualifiers = TABLET)
    fun `on a tablet the sitting stands beside the list, and stays there after a jump`() {
        show(ready(opened = tuesdayDetail))
        val row = composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        val pane = composeRule.onNodeWithText("Started here", useUnmergedTree = true)
        pane.getUnclippedBoundsInRoot().left shouldBeGreaterThanOrEqualTo row.getUnclippedBoundsInRoot().right
        composeRule.onNodeWithText("Play from where you stopped").performClick()
        calls.made shouldBe ["play 14 31000"]
    }

    @Test
    fun `turning the device keeps the sitting open in the other form`() {
        var width by mutableStateOf(1280.dp)
        state = ready(opened = tuesdayDetail)
        composeRule.setContent {
            val window =
                object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerDpSize get() = DpSize(width, 900.dp)
                }
            CompositionLocalProvider(LocalWindowInfo provides window) {
                ListenUpTheme(darkTheme = false, dynamicColor = false) {
                    ListeningHistoryContent(state = state, isOneBook = false, actions = calls.actions)
                }
            }
        }
        val inSheet = SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)
        composeRule.onNodeWithText("Started here", useUnmergedTree = true).assertExists()
        composeRule.onAllNodes(inSheet).assertCountEquals(0)
        width = 800.dp
        composeRule.onNodeWithText("Started here", useUnmergedTree = true).assertExists()
        composeRule.onNode(inSheet).assertExists()
        calls.made.shouldBeEmpty()
    }

    // Everything else it can be

    @Test
    fun `loading is said once`() {
        show(ListeningHistoryUiState.Loading)
        composeRule.onNodeWithContentDescription("Loading your listening history").assertIsDisplayed()
    }

    @Test
    fun `nothing yet leads to the Library`() {
        show(ListeningHistoryUiState.Empty)
        composeRule.onNodeWithText("Your listening shows up here, day by day.").assertIsDisplayed()
        composeRule.onNodeWithText("Go to Library").assertTouchTargetAtLeast().performClick()
        calls.made shouldBe ["library"]
    }

    @Test
    fun `an error offers another try`() {
        show(ListeningHistoryUiState.Error)
        composeRule.onNodeWithText("Couldn't load your listening history.").assertIsDisplayed()
        composeRule.onNodeWithText("Try again").assertTouchTargetAtLeast().performClick()
        calls.made shouldBe ["retry"]
    }

    // Large text

    @Test
    @Config(qualifiers = "en-rGB-w320dp-h700dp-xhdpi")
    fun `at 200 percent text each fact has its own line and nothing is cut`() {
        val tuesday: List<HistoryDay> = [week[2]]
        show(ready(tuesday), fontScale = 2f)
        ["9:41–10:38$PM", "1.5×", "on iPad"].forEach { fact ->
            composeRule.onNodeWithText(fact, useUnmergedTree = true).assertNoMidWordBreaks().assertNotClipped()
        }
    }

    @Test
    @Config(qualifiers = "en-rGB-w320dp-h700dp-xhdpi")
    fun `at 200 percent text the opened sitting scrolls to its last button`() {
        show(ready(opened = tuesdayDetail), fontScale = 2f)
        composeRule.onNodeWithText("Play from where you started").performScrollTo().assertIsDisplayed()
        composeRule
            .onNodeWithText("Play from where you stopped", useUnmergedTree = true)
            .assertNoMidWordBreaks()
            .assertNotClipped()
    }

    /** As it is drawn: broken after the arrow or not at all. */
    private fun String.noBreaks(): String = replace(' ', '\u00A0').replace("→\u00A0", "→ ")
}
