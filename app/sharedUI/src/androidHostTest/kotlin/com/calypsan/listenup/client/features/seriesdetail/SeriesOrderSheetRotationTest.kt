package com.calypsan.listenup.client.features.seriesdetail

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Rotation recreates the activity. The order sheet the reader had open must come back with it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeriesOrderSheetRotationTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun rotate(
        state: SeriesDetailUiState.Ready,
        to: String,
    ) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.show(state) }
            composeRule.onNodeWithContentDescription("All reading orders").performClick()
            composeRule.onNodeWithText("Reading orders").assertExists()

            RuntimeEnvironment.setQualifiers(to)
            scenario.recreate()
            scenario.onActivity { it.show(state) }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Reading orders").assertExists()
        }
    }

    /** One call site for both activities, as an app's own onCreate is: saved state is found again by where it was. */
    private fun ComponentActivity.show(state: SeriesDetailUiState.Ready) =
        setContent {
            ListenUpTheme(dynamicColor = false) {
                SeriesDetailContent(state, {}, {}, {}, {}, {}, {})
            }
        }

    @Test
    @Config(qualifiers = "w411dp-h3000dp")
    fun `a page that stays narrow keeps the sheet open`() = rotate(CosmereOrders.ultimate, to = "w420dp-h3000dp")

    @Test
    @Config(qualifiers = "w411dp-h3000dp")
    fun `a page that turns wide, its switcher on screen, keeps the sheet open`() = rotate(CosmereOrders.ultimate, to = "w914dp-h3000dp")

    @Test
    @Config(qualifiers = "w411dp-h3000dp")
    fun `a page whose switcher is below the fold once turned keeps the sheet open`() = rotate(CosmereOrders.ultimate, to = "w914dp-h320dp")
}
