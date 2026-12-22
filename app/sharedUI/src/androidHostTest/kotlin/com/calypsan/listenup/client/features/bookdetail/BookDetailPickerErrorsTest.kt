package com.calypsan.listenup.client.features.bookdetail

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailViewModel
import com.calypsan.listenup.client.testing.assertSaidOnlyInOpenSheet
import com.calypsan.listenup.client.testing.awaitText
import com.calypsan.listenup.client.testing.setContentWithAppMessages
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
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

/** Book Detail's shelf and collection pickers stay open when adding fails, over the page's snackbar: they say why. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class BookDetailPickerErrorsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val errors = ErrorBus()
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

    private fun show(): BookDetailViewModel {
        val viewModel =
            heldBookViewModel(
                BOOK_ID,
                HeldInbox(BookId(BOOK_ID)),
                errors,
                addingRefusedWith = TransportError.NetworkUnavailable(),
            )
        composeRule.setContentWithAppMessages(errors) {
            BookDetailScreen(
                bookId = BOOK_ID,
                onBackClick = {},
                onEditClick = {},
                onMatchDetailsClick = {},
                matchReceipt = {},
                onEditChaptersClick = {},
                onSeriesClick = {},
                onLookAtOrder = { _, _ -> },
                onContributorClick = {},
                onGenreClick = {},
                onTagClick = { _, _ -> },
                onMoodClick = { _, _ -> },
                onUserProfileClick = {},
                viewModel = viewModel,
            )
        }
        composeRule.awaitText("Held for review")
        return viewModel
    }

    @Test
    fun `a book that wasn't shelved is explained in the picker, and only there`() {
        val viewModel = show()
        composeRule.runOnIdle { viewModel.showShelfPicker() }
        composeRule.awaitText("1 book selected")

        composeRule.runOnIdle { viewModel.addBookToShelf("s1") }

        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { composeRule.runOnIdle { viewModel.hideShelfPicker() } }
    }

    @Test
    fun `a book that wasn't added to a collection is explained in the picker, and only there`() {
        val viewModel = show()
        composeRule.runOnIdle { viewModel.showCollectionPicker() }
        composeRule.awaitText("1 book selected")

        composeRule.runOnIdle { viewModel.addBookToCollection("c1") }

        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { composeRule.runOnIdle { viewModel.hideCollectionPicker() } }
    }

    @Test
    fun `adding that fails after the picker was closed is said on the page`() {
        val viewModel = show()

        composeRule.runOnIdle { viewModel.addBookToShelf("s1") }

        composeRule.awaitText(OFFLINE)
    }

    private companion object {
        const val BOOK_ID = "b1"

        /** The words Book Detail's state carries. */
        const val OFFLINE = "No internet connection. Check your network."
    }
}
