package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A page opened to look at an order keeps looking until the look ends, and never starts it again. */
@RunWith(RobolectricTestRunner::class)
class OpenSeriesPageTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val restoration = StateRestorationTester(composeRule)
    private lateinit var page: Page

    /** Stands in for the view model, which a killed process loses. */
    private class Page {
        var state by mutableStateOf<SeriesDetailUiState>(SeriesDetailUiState.Idle)
        val opened = mutableListOf<String>()

        fun load(seriesId: String) {
            opened += "$seriesId as followed"
            state = CosmereOrders.ultimate
        }

        fun lookAt(
            seriesId: String,
            orderId: String,
        ) {
            opened += "$seriesId looking at $orderId"
            state = CosmereOrders.justLooking()
        }
    }

    private fun open(lookAtOrderId: String? = "in-world") =
        restoration.setContent {
            val current = remember { Page() }
            SideEffect { page = current }
            OpenSeriesPage(
                seriesId = "cosmere",
                lookAtOrderId = lookAtOrderId,
                state = current.state,
                onLoad = current::load,
                onLookAt = current::lookAt,
            )
        }

    private fun becomes(state: SeriesDetailUiState) {
        composeRule.runOnIdle { page.state = state }
        composeRule.waitForIdle()
    }

    /** What the page asked for after its process was killed and it was opened again. */
    private fun reopened(): List<String> {
        composeRule.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        return composeRule.runOnIdle { page.opened.toList() }
    }

    @Test
    fun `a page with no order to look at opens in the one followed`() {
        open(lookAtOrderId = null)

        composeRule.runOnIdle { page.opened shouldBe ["cosmere as followed"] }
    }

    @Test
    fun `a page rebuilt after its look ended shows the order followed`() {
        open()
        becomes(CosmereOrders.publication)

        reopened() shouldBe ["cosmere as followed"]
    }

    @Test
    fun `a page rebuilt during a look is still looking`() {
        open()

        reopened() shouldBe ["cosmere looking at in-world"]
    }

    @Test
    fun `loading again during a look does not end it`() {
        open()
        becomes(SeriesDetailUiState.Loading)
        becomes(CosmereOrders.justLooking())

        reopened() shouldBe ["cosmere looking at in-world"]
    }

    @Test
    fun `a look that ended while the page loaded again has ended`() {
        open()
        becomes(SeriesDetailUiState.Loading)
        becomes(CosmereOrders.publication)

        reopened() shouldBe ["cosmere as followed"]
    }

    @Test
    fun `ending a look opens nothing again`() {
        open()
        becomes(CosmereOrders.publication)

        composeRule.runOnIdle { page.opened shouldBe ["cosmere looking at in-world"] }
    }
}
