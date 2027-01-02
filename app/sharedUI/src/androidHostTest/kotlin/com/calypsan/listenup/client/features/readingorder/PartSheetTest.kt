package com.calypsan.listenup.client.features.readingorder

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.calypsan.listenup.client.design.components.LocalAskServerAgain
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.features.seriesdetail.Cosmere
import com.calypsan.listenup.client.presentation.readingorder.PartPlayOffer
import com.calypsan.listenup.client.presentation.readingorder.PartSheetUiState
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.isLiveRegion
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sheet of a story in an order: what it says, what its button plays, and marking it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h800dp")
class PartSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val calls = mutableListOf<String>()
    private var state by mutableStateOf<PartSheetUiState>(PartSheetUiState.Loading)

    private fun render(initial: PartSheetUiState) {
        state = initial
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalAskServerAgain provides {}) {
                    PartSheet(
                        state = state,
                        book = Cosmere.book("lanterns", ChooserFixtures.BOOK, "other", null),
                        actions =
                            PartSheetActions(
                                onPlay = { calls += "play" },
                                onStartOver = { calls += "over" },
                                onOpenBook = { calls += "open:$it" },
                                onMarkFinished = { calls += "mark:$it" },
                                onDismiss = { calls += "dismiss" },
                            ),
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun tap(label: String) = composeRule.onNode(hasClickAction() and hasText(label)).performScrollTo().performClick()

    @Test
    fun `an unstarted story says how long it is, plays, opens its book and can be marked`() {
        render(PartSheetFixtures.notStarted)

        composeRule.onNodeWithText("Salt and Ivory").assert(isHeading()).assertIsDisplayed()
        composeRule
            .onNodeWithText("from Lanterns Over Marrow Bay · Ch\u00A011–20")
            .assertContentDescriptionEquals("from Lanterns Over Marrow Bay, chapters 11 to 20")
        composeRule.onNodeWithText("Not started · 5h 3m").assertIsDisplayed()
        tap("Play")
        tap("Open Lanterns Over Marrow Bay")
        tap("Mark as finished")

        calls shouldBe ["play", "open:lanterns", "mark:true"]
    }

    @Test
    fun `a story under way continues`() {
        render(
            PartSheetFixtures.notStarted.copy(
                progress = EntryProgressUi.InProgress(39, 0.39f, 230.minutes.inWholeMilliseconds),
                play = PartPlayOffer.Continue,
            ),
        )

        composeRule.onNodeWithText("39% · 3h 50m left").assertIsDisplayed()
        tap("Continue")

        calls shouldBe ["play"]
    }

    @Test
    fun `marking changes the sheet in place, says so, and offers the way back`() {
        render(PartSheetFixtures.notStarted)

        state = PartSheetFixtures.finished
        composeRule.waitForIdle()

        composeRule.onNode(isLiveRegion() and hasText("Finished", substring = true)).assertIsDisplayed()
        composeRule.onNodeWithText("Listen again").assertIsDisplayed()
        tap("Mark as not finished")

        calls shouldBe ["mark:false"]
    }

    @Test
    fun `a finished story begun again continues or starts over`() {
        render(PartSheetFixtures.finished.copy(play = PartPlayOffer.ContinueOrStartOver))

        tap("Continue")
        tap("Start over")

        calls shouldBe ["play", "over"]
    }

    @Test
    fun `a story finished with its whole book is marked on the book's page, not here`() {
        render(PartSheetFixtures.finished.copy(isFinishedWithBook = true))

        composeRule.onNodeWithText("Finished with Lanterns Over Marrow Bay").assertIsDisplayed()
        composeRule.onNodeWithText("Mark as not finished").assertDoesNotExist()
    }

    @Test
    fun `an older server takes no marks, and the row says why`() {
        val older = FeatureAvailability.NeedsNewerServer("0.9.22", "0.9.20", isAdmin = true)
        render(PartSheetFixtures.notStarted.copy(marking = older))

        composeRule.onNode(hasClickAction() and hasText("Needs ListenUp server 0.9.22 or newer")).assertExists()
        composeRule.onNodeWithText("Play").assertIsDisplayed()
    }

    @Test
    fun `a story that has gone closes its sheet`() {
        render(PartSheetUiState.Gone)

        calls shouldBe ["dismiss"]
    }

    @Test
    @Config(qualifiers = "w320dp-h900dp")
    fun `at the largest font its words and buttons are whole`() {
        RuntimeEnvironment.setFontScale(2f)
        render(PartSheetFixtures.finished)

        ["Salt and Ivory", "Listen again", "Open Lanterns Over Marrow Bay", "Mark as not finished"].forEach {
            composeRule.onNodeWithText(it, useUnmergedTree = true).performScrollTo().assertNotClipped()
        }
    }
}

/** The sheet of "Salt and Ivory", a story of [ChooserFixtures.BOOK]. */
internal object PartSheetFixtures {
    val notStarted =
        PartSheetUiState.Ready(
            bookId = "lanterns",
            bookTitle = ChooserFixtures.BOOK,
            name = "Salt and Ivory",
            note = EntryNote.FromBook(ChooserFixtures.BOOK),
            chapters = ShownChapters(11, 20),
            durationMs = 303.minutes.inWholeMilliseconds,
            progress = null,
            finishedAtMs = null,
            isFinishedWithBook = false,
            play = PartPlayOffer.Play,
            marking = FeatureAvailability.Available,
        )

    val finished =
        notStarted.copy(
            progress = EntryProgressUi.Finished,
            finishedAtMs = 1_798_020_000_000L,
            play = PartPlayOffer.ListenAgain,
        )
}
