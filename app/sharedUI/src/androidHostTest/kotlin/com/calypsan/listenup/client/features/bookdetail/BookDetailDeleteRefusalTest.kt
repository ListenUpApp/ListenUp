package com.calypsan.listenup.client.features.bookdetail

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.features.shell.components.AppMessages
import com.calypsan.listenup.client.testing.Windows
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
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

/** A refused delete is said in one place, once: in the dialog when it can name the book in the way, app-wide if not. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = Windows.PHONE)
class BookDetailDeleteRefusalTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before
    fun startKoinForTheScreen() {
        startKoin { modules(bookDetailScreenModule(BOOK_ID, sessionScope)) }
    }

    @After
    fun stopKoinAfterTheScreen() {
        stopKoin()
        sessionScope.cancel()
    }

    @Test
    fun `a folder shared with another book is said in the dialog, and nowhere else once it closes`() {
        deleteRefusedWith(BookError.FolderNotExclusive(otherBookId = "b2", otherBookTitle = "Joyland"))

        await(BLOCKED)
        composeRule.onNodeWithText(TITLE, substring = true).assertExists()
        composeRule.onNodeWithText("Cancel").performClick()

        everShown("Joyland", FOLDER_SHARED) shouldBe 0
    }

    @Test
    fun `any other refusal closes the dialog and is said once, app-wide`() {
        deleteRefusedWith(TransportError.NetworkUnavailable())

        await(OFFLINE)
        composeRule.onNodeWithText(TITLE, substring = true).assertDoesNotExist()
        count(OFFLINE) shouldBe 1

        // Past the longest a snackbar stays.
        composeRule.mainClock.advanceTimeBy(11_000)
        everShown(OFFLINE) shouldBe 0
        composeRule.onNodeWithText(TITLE, substring = true).assertDoesNotExist()
    }

    private fun deleteRefusedWith(error: AppError) {
        val errors = ErrorBus()
        val viewModel =
            heldBookViewModel(BOOK_ID, HeldInbox(BookId(BOOK_ID)), errors, deletion = AppResult.Failure(error))
        val snackbars = SnackbarHostState()
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbars) {
                    Box {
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
                        AppMessages(snackbars, onReconnect = {}, errorBus = errors)
                    }
                }
            }
        }
        await("Held for review")
        composeRule.onNodeWithContentDescription("More actions").performClick()
        composeRule.onNodeWithText("Delete from server…").performClick()
        composeRule.onNodeWithText("Delete book").performClick()
    }

    private fun count(text: String) = composeRule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun await(text: String) = composeRule.waitUntil(TIMEOUT_MS) { count(text) > 0 }

    /** How often any of [texts] is on screen over the next 20 seconds. */
    private fun everShown(vararg texts: String): Int {
        var shown = 0
        repeat(80) {
            composeRule.mainClock.advanceTimeBy(250)
            composeRule.waitForIdle()
            shown += texts.sumOf(::count)
        }
        return shown
    }

    private companion object {
        const val BOOK_ID = "b1"
        const val TITLE = "Delete “"
        const val BLOCKED = "“Joyland” is in the same folder"
        const val FOLDER_SHARED = "shares this book's folder"
        const val OFFLINE = "Can't reach the server. Check your connection."
    }
}
