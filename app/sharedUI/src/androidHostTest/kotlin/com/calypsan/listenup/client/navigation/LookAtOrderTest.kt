package com.calypsan.listenup.client.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.calypsan.listenup.client.features.seriesdetail.CosmereOrders
import com.calypsan.listenup.client.features.seriesdetail.OpenSeriesPage
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.testing.NavDisplayTestHarness
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.calypsan.listenup.client.features.seriesdetail.rememberSeriesPageLook

/** Looking at a reading order from Book Detail, on a real back stack with the app's saved state and view models. */
@RunWith(RobolectricTestRunner::class)
class LookAtOrderTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val harness = NavDisplayTestHarness(composeRule)
    private lateinit var page: Page

    /**
     * Stands in for the series page's view model, which only its own module can make. Like the real one, it starts
     * nothing again when it is opened the way it already is.
     */
    class Page : ViewModel() {
        var state by mutableStateOf<SeriesDetailUiState>(SeriesDetailUiState.Idle)
            private set
        private var opened: Pair<String, String?>? = null

        fun open(
            seriesId: String,
            orderId: String?,
        ) {
            if (opened == seriesId to orderId) return
            opened = seriesId to orderId
            state = if (orderId == null) CosmereOrders.publication else CosmereOrders.justLooking()
        }

        fun pickPublication() {
            state = CosmereOrders.publication
        }
    }

    private fun startAtABook() =
        harness.composeBackStack(BookDetail("wok")) {
            entry<SeriesDetail> { args ->
                val current = viewModel { Page() }
                page = current
                OpenSeriesPage(
                    seriesId = args.seriesId,
                    lookAtOrderId = args.lookAtOrderId,
                    look = rememberSeriesPageLook(args.seriesId, args.lookAtOrderId),
                    state = current.state,
                    onLoad = { current.open(it, orderId = null) },
                    onLookAt = current::open,
                )
            }
        }

    private fun lookAtChronology() {
        harness.navigateBy { lookAtOrder("cosmere", "in-world") }
        composeRule.waitForIdle()
    }

    private fun isLooking() = composeRule.runOnIdle { (page.state as SeriesDetailUiState.Ready).order.justLooking != null }

    @Test
    fun `an order is looked at on its own series`() {
        startAtABook()
        lookAtChronology()

        val route = harness.currentBackStack.last() as SeriesDetail
        (route.seriesId to route.lookAtOrderId) shouldBe ("cosmere" to "in-world")
        isLooking() shouldBe true
    }

    @Test
    fun `an order looked at again, over a page where that look ended, is looked at`() {
        startAtABook()
        lookAtChronology()
        composeRule.runOnIdle { page.pickPublication() }
        composeRule.waitForIdle()
        harness.navigate(BookDetail("elantris"))
        composeRule.waitForIdle()
        lookAtChronology()

        isLooking() shouldBe true
    }

    @Test
    fun `back from a second look, the first page is as it was left`() {
        startAtABook()
        lookAtChronology()
        composeRule.runOnIdle { page.pickPublication() }
        composeRule.waitForIdle()
        lookAtChronology()
        harness.pop()
        composeRule.waitForIdle()

        isLooking() shouldBe false
    }
}
