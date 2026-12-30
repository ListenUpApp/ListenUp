package com.calypsan.listenup.client.features.documentviewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import com.calypsan.listenup.client.design.components.StandingOffer
import com.calypsan.listenup.client.features.nowplaying.loadedPlayerState
import com.calypsan.listenup.client.features.nowplaying.samplePlayerProgress
import com.calypsan.listenup.client.foldable.Fold
import com.calypsan.listenup.client.foldable.LocalFold
import com.calypsan.listenup.client.foldable.Posture
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MESSAGE = "Playing The Miller's Wheel. You were at Ch 1 · 5:00"
private const val BAR_DP = 48
private const val PAGES = "pages"
private const val SCRUBBER = "scrubber"

/** An offer that stands in the reader covers neither the page, nor its tools, nor the player's controls. */
@RunWith(RobolectricTestRunner::class)
class OfferInTheReaderTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val standing = StandingOffer()
    private var isChromeVisible by mutableStateOf(true)

    private fun show(foldOf: (dp: (Int) -> Int) -> Fold = { Fold.None }) {
        composeRule.setContent {
            val density = LocalDensity.current
            val bar = with(density) { BAR_DP.dp.roundToPx() }
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bar))
                    .build()
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                CompositionLocalProvider(
                    LocalFold provides foldOf { with(density) { it.dp.roundToPx() } },
                    LocalStandingOffer provides standing,
                    LocalSnackbarHostState provides SnackbarHostState(),
                ) {
                    MaterialTheme {
                        ReaderFrame(
                            state = loadedPlayerState(coverPath = "/nonexistent/cover.jpg"),
                            progress = { samplePlayerProgress },
                            actions = ReaderPlayerActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
                            chromeVisible = isChromeVisible,
                            topBar = {},
                            scrubber = { Box(Modifier.fillMaxWidth().height(64.dp).testTag(SCRUBBER)) },
                            pages = { Box(Modifier.fillMaxSize().testTag(PAGES)) },
                        )
                    }
                }
            }
        }
        composeRule.runOnIdle {
            standing.replaceWith {
                val _ = showSnackbar(MESSAGE, "Undo", withDismissAction = true, duration = SnackbarDuration.Indefinite)
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Undo").assertIsDisplayed().assertHasClickAction()
    }

    private fun offer() = composeRule.onNode(theOffer).getUnclippedBoundsInRoot()

    private fun bottomOf(description: String): Dp =
        composeRule
            .onNodeWithContentDescription(description)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .bottom

    private fun assertUnderTheControlsOfThePane() {
        val pane = composeRule.onNodeWithTag(READER_LISTENING_PANE_TAG).getUnclippedBoundsInRoot()
        val offer = offer()
        offer.left shouldBeGreaterThanOrEqualTo pane.left
        offer.right shouldBeLessThanOrEqualTo pane.right
        offer.bottom shouldBeLessThanOrEqualTo pane.bottom
        ["Pause", "Next chapter", "Playback speed"].forEach { bottomOf(it) shouldBeLessThanOrEqualTo offer.top }
    }

    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    @Test
    fun `on a tablet it stands in the player's pane, under the controls`() {
        show()
        assertUnderTheControlsOfThePane()
        offer().bottom shouldBeLessThanOrEqualTo 800.dp - BAR_DP.dp
    }

    @Config(qualifiers = "w673dp-h841dp-xxhdpi")
    @Test
    fun `half open like a book it stands on the player's side`() {
        show { px -> Fold(Posture.BOOK, IntRect(px(330), 0, px(342), px(841))) }
        assertUnderTheControlsOfThePane()
        offer().bottom shouldBeLessThanOrEqualTo 841.dp - BAR_DP.dp
    }

    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    @Test
    fun `on a phone it stands between the page and what is docked under it`() {
        show()
        composeRule.onNodeWithTag(PAGES).getUnclippedBoundsInRoot().bottom shouldBeLessThanOrEqualTo offer().top
        offer().bottom shouldBeLessThanOrEqualTo composeRule.onNodeWithTag(SCRUBBER).getUnclippedBoundsInRoot().top
        val play = composeRule.onNodeWithContentDescription("Pause").getUnclippedBoundsInRoot()
        offer().bottom shouldBeLessThanOrEqualTo play.top
    }

    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    @Test
    fun `on a phone with the tools hidden it stands above the navigation bar`() {
        show()
        composeRule.runOnIdle { isChromeVisible = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Undo").assertIsDisplayed()
        offer().bottom shouldBeLessThanOrEqualTo 891.dp - BAR_DP.dp
    }

    private companion object {
        val theOffer = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyDescendant(hasText(MESSAGE))
    }
}
