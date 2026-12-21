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
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Following an order is confirmed with Undo, for that pick only, and only while its page is open. */
@RunWith(RobolectricTestRunner::class)
class SeriesOrderSnackbarTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val events = Channel<SeriesDetailEvent>(Channel.BUFFERED)
    private val eventFlow = events.receiveAsFlow()
    private val undone = mutableListOf<OrderUndoToken>()
    private val snackbars = SnackbarHostState()
    private var seriesId by mutableStateOf("cosmere")
    private var isOpen by mutableStateOf(true)
    private var isOpeningEditor = false

    @Before
    fun openPage() {
        composeRule.setContent {
            val appScope = rememberCoroutineScope()
            CompositionLocalProvider(LocalSnackbarHostState provides snackbars) {
                Column {
                    if (isOpen) {
                        SeriesOrderSnackbar(
                            seriesId = seriesId,
                            events = eventFlow,
                            onUndo = { undone += it },
                            messageScope = appScope,
                            outlivesPage = { isOpeningEditor },
                        )
                    }
                    SnackbarHost(snackbars)
                }
            }
        }
    }

    private fun follow(
        choice: SeriesOrderChoiceUi,
        orderName: String? = null,
    ): OrderUndoToken {
        val token = OrderUndoToken()
        val _ = events.trySend(SeriesDetailEvent.OrderFollowed(choice, orderName, "cosmere", "Cosmere", token))
        return token
    }

    private fun awaitText(text: String) =
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }

    private fun awaitGone(text: String) =
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }

    @Test
    fun `following an order names it and its series, and Undo takes back that pick`() {
        val token = follow(CosmereOrders.ultimateChoice, CosmereOrders.ULTIMATE)
        awaitText("Following Ultimate Read Order for Cosmere")

        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()

        undone shouldHaveSize 1
        undone.single() shouldBeSameInstanceAs token
    }

    @Test
    fun `a newer pick replaces the confirmation showing, and Undo is the newer one's`() {
        val _ = follow(CosmereOrders.ultimateChoice, CosmereOrders.ULTIMATE)
        awaitText("Following Ultimate Read Order for Cosmere")

        val newer = follow(SeriesOrderChoiceUi.Publication)
        awaitText("Following Publication order for Cosmere")
        awaitGone("Following Ultimate Read Order for Cosmere")
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()

        undone shouldHaveSize 1
        undone.single() shouldBeSameInstanceAs newer
    }

    @Test
    fun `opening another series takes the confirmation down, undoing nothing`() {
        val _ = follow(SeriesOrderChoiceUi.Series)
        awaitText("Following Series order for Cosmere")

        seriesId = "mistborn"
        awaitGone("Following Series order for Cosmere")

        snackbars.currentSnackbarData.shouldBeNull()
        undone shouldHaveSize 0
    }

    @Test
    fun `leaving the page takes the confirmation down, undoing nothing`() {
        val _ = follow(SeriesOrderChoiceUi.Series)
        awaitText("Following Series order for Cosmere")

        isOpen = false
        awaitGone("Following Series order for Cosmere")

        undone shouldHaveSize 0
    }

    @Test
    fun `opening a new order's editor leaves its confirmation up, and Undo still takes back the pick`() {
        val token = follow(CosmereOrders.ultimateChoice, CosmereOrders.ULTIMATE)
        awaitText("Following Ultimate Read Order for Cosmere")

        isOpeningEditor = true
        isOpen = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Following Ultimate Read Order for Cosmere").assertExists()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()

        undone shouldHaveSize 1
        undone.single() shouldBeSameInstanceAs token
    }
}
