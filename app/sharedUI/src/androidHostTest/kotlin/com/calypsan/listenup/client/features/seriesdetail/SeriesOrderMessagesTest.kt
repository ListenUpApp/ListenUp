package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.presentation.seriesdetail.OrderMade
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** An order made on the series page opens its editor, and the confirmation of following it goes along, while Undo can work. */
@RunWith(RobolectricTestRunner::class)
class SeriesOrderMessagesTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val events = Channel<SeriesDetailEvent>(Channel.BUFFERED)
    private val made = Channel<OrderMade>(Channel.BUFFERED)
    private val undone = mutableListOf<OrderUndoToken>()
    private val opened = mutableListOf<String>()
    private val snackbars = SnackbarHostState()
    private val pageLifetime = Job()
    private var isPageShowing by mutableStateOf(true)
    private val confirmation = "Following Ultimate Read Order for Cosmere"

    @Before
    fun openPage() {
        composeRule.setContent {
            val appScope = rememberCoroutineScope()
            CompositionLocalProvider(LocalSnackbarHostState provides snackbars) {
                Column {
                    if (isPageShowing) {
                        SeriesOrderMessages(
                            seriesId = "cosmere",
                            events = events.receiveAsFlow(),
                            orderMade = made.receiveAsFlow(),
                            onUndo = { undone += it },
                            onOrderMade = { orderId ->
                                opened += orderId
                                // The editor is pushed over the page, which leaves the screen.
                                isPageShowing = false
                            },
                            messageScope = appScope,
                            undoLifetime = pageLifetime,
                        )
                    }
                    SnackbarHost(snackbars)
                }
            }
        }
    }

    private fun makeAndFollow(): OrderUndoToken {
        val token = OrderUndoToken()
        val _ =
            events.trySend(
                SeriesDetailEvent.OrderFollowed(CosmereOrders.ultimateChoice, CosmereOrders.ULTIMATE, "cosmere", "Cosmere", token),
            )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(confirmation).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = made.trySend(OrderMade(orderId = "ultimate", seriesId = "cosmere"))
        composeRule.waitForIdle()
        return token
    }

    @Test
    fun `an order made here opens its editor, and its confirmation stays up there with an Undo that works`() {
        val token = makeAndFollow()

        opened shouldBe ["ultimate"]
        composeRule.onNodeWithText(confirmation).assertExists()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()

        undone shouldBe [token]
    }

    @Test
    fun `once the page has gone for good its confirmation goes too, since its Undo could do nothing`() {
        makeAndFollow()

        pageLifetime.cancel()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(confirmation).fetchSemanticsNodes().isEmpty()
        }

        undone.shouldBeEmpty()
    }
}
