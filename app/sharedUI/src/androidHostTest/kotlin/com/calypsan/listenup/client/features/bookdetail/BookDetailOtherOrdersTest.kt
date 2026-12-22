package com.calypsan.listenup.client.features.bookdetail

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.domain.model.BookOrders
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
import kotlinx.coroutines.flow.MutableStateFlow

private const val TIMEOUT_MS = 5_000L

/**
 * Book Detail's quiet line opens the list of the other orders, and one of those opens its series page showing it.
 * Through the real [BookDetailScreen] over a real view model, so an order lost on the way fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = Windows.PHONE)
class BookDetailOtherOrdersTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val chronology =
        BookOrderRow(
            orderId = "o1",
            orderName = "In-world chronology",
            makerName = "Jess",
            number = 9,
            total = 18,
            seriesId = "cosmere",
            seriesName = "Cosmere",
        )
    private val orders = MutableStateFlow(BookOrders(others = [chronology]))
    private val lookedAt = mutableListOf<Pair<String, String>>()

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
    fun `an order in the list closes it and is looked at on its own series`() {
        render()
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithText(QUIET_LINE).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(QUIET_LINE).performClick()
        composeRule.onNodeWithText("In-world chronology").performClick()

        composeRule.runOnIdle { lookedAt shouldBe ["cosmere" to "o1"] }
        composeRule.onNodeWithText("In-world chronology").assertDoesNotExist()
    }

    @Test
    fun `a list whose last order went away stays closed when one comes back`() {
        render()
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithText(QUIET_LINE).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(QUIET_LINE).performClick()
        composeRule.onNodeWithText("In-world chronology").assertExists()

        orders.value = BookOrders()
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithText(QUIET_LINE).fetchSemanticsNodes().isEmpty()
        }
        orders.value = BookOrders(others = [chronology])
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithText(QUIET_LINE).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("In-world chronology").assertDoesNotExist()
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
                        onLookAtOrder = { seriesId, orderId -> lookedAt += seriesId to orderId },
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

    private fun viewModel() =
        heldBookViewModel(
            heldBookId = BOOK_ID,
            inbox = HeldInbox(BookId(BOOK_ID)),
            orders = orders,
        )

    private companion object {
        const val BOOK_ID = "b1"
        const val QUIET_LINE = "In 1 reading order"
    }
}
