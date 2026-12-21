package com.calypsan.listenup.client.features.bookdetail

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailViewModel
import com.calypsan.listenup.client.testing.Windows
import com.calypsan.listenup.core.BookId
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val TIMEOUT_MS = 5_000L

/**
 * Releasing a held book asks first (spec §7): the held section's Release opens "Release to
 * everyone?", and only its own Release sends the book out. Rendered through the real
 * [BookDetailScreen] over a real [BookDetailViewModel], so a Release wired straight to the release
 * call — skipping the question — fails here, not just in review.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = Windows.PHONE)
class BookDetailReleaseConfirmationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val inbox = HeldInbox(BookId(BOOK_ID))

    // The screen's busy button reads the real PlayerSession; it lives here, cancelled after each test.
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before
    fun startKoinForTheScreen() {
        startKoin {
            modules(bookDetailScreenModule(BOOK_ID, sessionScope))
        }
    }

    @After
    fun stopKoinAfterTheScreen() {
        stopKoin()
        sessionScope.cancel()
    }

    @Test
    fun `Release asks before it releases, and only the dialog's Release sends the book`() {
        render()
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithText(HELD_FOR_REVIEW).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(RELEASE_TO_MEMBERS).performClick()

        composeRule.onNodeWithText(CONFIRM_TITLE).assertExists()
        composeRule.runOnIdle { inbox.releases shouldBe 0 }

        // The dialog's Release: the held panel's button says "Release to members".
        composeRule.onNodeWithText(RELEASE).performClick()

        composeRule.waitUntil(TIMEOUT_MS) { inbox.releases == 1 }
        composeRule.onNodeWithText(CONFIRM_TITLE).assertDoesNotExist()
    }

    @Test
    fun `Cancel closes the question and releases nothing`() {
        render()
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithText(HELD_FOR_REVIEW).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(RELEASE_TO_MEMBERS).performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithText(CONFIRM_TITLE).assertDoesNotExist()
        composeRule.runOnIdle { inbox.releases shouldBe 0 }
    }

    private fun render() {
        val viewModel = viewModel()
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalSnackbarHostState provides SnackbarHostState()) {
                    BookDetailScreen(
                        bookId = BOOK_ID,
                        onBackClick = {},
                        onEditClick = {},
                        onMatchDetailsClick = {},
                        matchReceipt = {},
                        onEditChaptersClick = {},
                        onSeriesClick = {},
                        onContributorClick = {},
                        onGenreClick = {},
                        onTagClick = { _, _ -> },
                        onMoodClick = { _, _ -> },
                        onUserProfileClick = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
    }

    private fun viewModel() = heldBookViewModel(BOOK_ID, inbox)

    private companion object {
        const val BOOK_ID = "b1"
        const val HELD_FOR_REVIEW = "Held for review"
        const val RELEASE = "Release"
        const val RELEASE_TO_MEMBERS = "Release to members"
        const val CONFIRM_TITLE = "Release to members?"
    }
}
