package com.calypsan.listenup.client.features.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.api.error.SyncError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.usecase.collection.AddBooksToCollectionUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.AddBooksToShelfUseCase
import com.calypsan.listenup.client.features.bookdetail.components.RatingBreakdownSheet
import com.calypsan.listenup.client.features.library.components.BookSelectionScaffold
import com.calypsan.listenup.client.features.library.components.BookSelectionScaffoldState
import com.calypsan.listenup.client.features.library.components.rememberBookSelectionScaffoldState
import com.calypsan.listenup.client.features.readingorder.ActionLog
import com.calypsan.listenup.client.features.readingorder.EditorFixtures
import com.calypsan.listenup.client.features.readingorder.components.AddBooksSheet
import com.calypsan.listenup.client.presentation.books.BookMultiSelectViewModel
import com.calypsan.listenup.client.testing.assertSaidOnlyInOpenSheet
import com.calypsan.listenup.client.testing.awaitText
import com.calypsan.listenup.client.testing.setContentWithAppMessages
import com.calypsan.listenup.client.testing.timesOnScreen
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shelf and collection pickers, and the sheets like them, stay open when adding fails: each says why itself. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class OpenPickerErrorsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val errors = ErrorBus()
    private var isOpen by mutableStateOf(true)
    private val offline = TransportError.NetworkUnavailable()

    private fun multiSelect() =
        BookMultiSelectViewModel(
            userRepository = mock { every { observeCurrentUser() } returns flowOf(admin) },
            collectionRepository = mock { every { observeCollections() } returns flowOf([]) },
            shelfRepository = mock { every { observeMyShelves(any()) } returns flowOf([]) },
            addBooksToShelfUseCase =
                mock<AddBooksToShelfUseCase> {
                    everySuspend { invoke(any(), any()) } returns AppResult.Failure(offline)
                },
            addBooksToCollectionUseCase =
                mock<AddBooksToCollectionUseCase> {
                    everySuspend { invoke(any(), any()) } returns AppResult.Failure(offline)
                },
            createShelfUseCase = mock(MockMode.autoUnit),
            createCollectionUseCase = mock(MockMode.autoUnit),
            errorBus = errors,
        )

    @Test
    fun `books that weren't shelved are explained in the shelf picker, and only there`() {
        val viewModel = multiSelect()
        lateinit var pickers: BookSelectionScaffoldState
        composeRule.setContentWithAppMessages(errors) {
            pickers = rememberBookSelectionScaffoldState()
            BookSelectionScaffold(multiSelect = viewModel, state = pickers)
        }
        composeRule.runOnIdle { pickers.shelveOne("b1", viewModel) }
        composeRule.awaitText("1 book selected")

        composeRule.runOnIdle { viewModel.addSelectedToShelf("s1") }

        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { composeRule.runOnIdle { pickers.closeShelfPicker(viewModel) } }
    }

    @Test
    fun `books that weren't added to a collection are explained in the collection picker, and only there`() {
        val viewModel = multiSelect()
        lateinit var pickers: BookSelectionScaffoldState
        composeRule.setContentWithAppMessages(errors) {
            pickers = rememberBookSelectionScaffoldState()
            BookSelectionScaffold(multiSelect = viewModel, state = pickers)
        }
        composeRule.runOnIdle { viewModel.enterSelectionMode("b1") }
        composeRule.awaitText("Add to collection")
        composeRule.onNodeWithText("Add to collection").performClick()
        composeRule.awaitText("1 book selected")

        composeRule.runOnIdle { viewModel.addSelectedToCollection("c1") }

        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) {
            composeRule.runOnIdle { pickers.closeCollectionPicker(viewModel) }
        }
    }

    private fun showRatings() = composeRule.setContentWithAppMessages(errors) { if (isOpen) Ratings() }

    @Composable
    private fun Ratings() =
        RatingBreakdownSheet(
            breakdown = [],
            canRefresh = true,
            isRefreshingExternal = false,
            onRefresh = { errors.emit(offline) },
            onDismiss = {},
            nowMs = 0L,
        )

    @Test
    fun `ratings that didn't refresh are explained in the sources sheet, and only there`() {
        showRatings()

        composeRule.onNodeWithText("Refresh ratings").performClick()

        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { isOpen = false }
    }

    @Test
    fun `books that weren't added to an order are explained in the sheet they were chosen in, and only there`() {
        composeRule.setContentWithAppMessages(errors) {
            if (isOpen) {
                AddBooksSheet(
                    seriesName = "Cosmere",
                    state = EditorFixtures.addBooks,
                    actions = ActionLog().actions.copy(onAddSelectedBooks = { errors.emit(offline) }),
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Add 1 book").performClick()

        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { isOpen = false }
    }

    @Test
    fun `the lost connection isn't the sheet's to explain, and is said once it closes`() {
        showRatings()

        composeRule.runOnIdle { errors.emit(SyncError.RealtimeDisconnected()) }
        composeRule.waitForIdle()
        composeRule.timesOnScreen(DISCONNECTED) shouldBe 0
        composeRule.runOnIdle { isOpen = false }

        composeRule.awaitText(DISCONNECTED)
    }

    private companion object {
        const val OFFLINE = "Can't reach the server. Check your connection."
        const val DISCONNECTED = "Lost connection to server. Changes may be delayed."

        val admin =
            User(
                id = UserId("user-1"),
                email = "reader@example.com",
                displayName = "Reader",
                isAdmin = true,
                createdAtMs = 0L,
                updatedAtMs = 0L,
            )
    }
}
