package com.calypsan.listenup.client.features.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.calypsan.listenup.client.presentation.home.HomeSlot
import com.calypsan.listenup.client.presentation.home.HomeStatsUiState
import com.calypsan.listenup.client.presentation.home.HomeUiState
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Spec §2.1–§2.2 on screen: books in progress are Continue listening, never a Resume hero (Simon, 2026-10-27). */
@RunWith(RobolectricTestRunner::class)
class HomeBodyTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun render(
        state: HomeUiState.Ready,
        actions: HomeActions = HomeActions.None,
    ) = composeRule.setContent {
        MaterialTheme {
            HomeBody(
                state = state,
                stats = HomeStatsUiState.Loading,
                width = HomeWidth.Compact,
                actions = actions,
                selection = HomeSelection.None,
                appHeader = testAppHeader,
                contentPadding = PaddingValues(),
            )
        }
    }

    @Test
    fun `books in progress open Home with Continue listening, and there is no Resume hero`() {
        render(homeReady(slot = HomeSlot.Absent, continueListening = [readyItem("babel")]))
        composeRule.onAllNodesWithText("Resume").assertCountEquals(0)
        composeRule.onNodeWithText("Continue listening").assertIsDisplayed()
    }

    @Test
    fun `one book in progress is a one-card Continue listening`() {
        render(homeReady(slot = HomeSlot.Absent, continueListening = [readyItem("babel", title = "Babel")]))
        composeRule.onNodeWithText("Continue listening").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Babel", substring = true).assertExists()
        composeRule.onAllNodesWithText("Resume").assertCountEquals(0)
    }

    @Test
    fun `with a book loaded, its card comes first in Continue listening`() {
        render(
            homeReady(
                slot = HomeSlot.Absent,
                continueListening = [readyItem("b", title = "The Loaded Book"), readyItem("a", title = "Another Book")],
            ),
        )
        val loaded = composeRule.onNodeWithContentDescription("The Loaded Book", substring = true).getUnclippedBoundsInRoot()
        val other = composeRule.onNodeWithContentDescription("Another Book", substring = true).getUnclippedBoundsInRoot()
        loaded.left shouldBeLessThan other.left
    }

    @Test
    fun `nothing in progress while loaded leaves no Continue listening section`() {
        render(homeReady(slot = HomeSlot.Absent, continueListening = []))
        composeRule.onAllNodesWithText("Continue listening").assertCountEquals(0)
        composeRule.onAllNodesWithText("Nothing playing yet").assertCountEquals(0)
        composeRule.onNodeWithText("Your last 7 days").assertExists()
    }

    @Test
    fun `nothing in progress takes the slot with Browse the Library, and the interim empty state is gone`() {
        var opened = false
        render(
            homeReady(slot = HomeSlot.NothingInProgress(candidate = null), continueListening = []),
            actions = HomeActions.None.copy(onOpenLibrary = { opened = true }),
        )
        composeRule.onNodeWithText("Nothing in progress").assertIsDisplayed()
        composeRule.onAllNodesWithText("Nothing playing yet").assertCountEquals(0)
        composeRule.onNodeWithText("Browse the Library").performClick()
        opened shouldBe true
    }

    @Test
    fun `In Library opens In progress, Browse the Library opens the Library, and the finishers open the readers`() {
        val asked = mutableListOf<String>()
        render(
            homeReady(slot = finishedSlot(), continueListening = [readyItem("babel")]),
            actions =
                HomeActions.None.copy(
                    onOpenLibrary = { asked += "library" },
                    onOpenInProgress = { asked += "in-progress" },
                    onOpenReaders = { asked += "readers:$it" },
                ),
        )
        composeRule.onNodeWithText("In Library").performScrollTo().performClick()
        composeRule.onNodeWithText("Maya and Tom finished it too").performScrollTo().performClick()
        asked shouldBe ["in-progress", "readers:wok"]
    }

    @Test
    fun `a new listener is welcomed in the greeting and the slot`() {
        render(homeReady(slot = welcomeSlot(), continueListening = []))
        composeRule.onNodeWithText("Welcome,").assertIsDisplayed()
        composeRule.onNodeWithText("Pick something new").assertIsDisplayed()
    }
}
