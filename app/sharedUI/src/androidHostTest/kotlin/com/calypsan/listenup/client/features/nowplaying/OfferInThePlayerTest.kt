package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import com.calypsan.listenup.client.design.components.StandingOffer
import com.calypsan.listenup.client.foldable.Fold
import com.calypsan.listenup.client.foldable.LocalFold
import com.calypsan.listenup.client.foldable.Posture
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MESSAGE = "Playing The Miller's Wheel. You were 5 minutes into Tales from the Mill."
private const val BAR_DP = 48

/** An offer that stands in the open player covers neither the controls nor the system's bars, in every shape it takes. */
@RunWith(RobolectricTestRunner::class)
class OfferInThePlayerTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val standing = StandingOffer()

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
                        NowPlayingScreen(
                            state = loadedPlayerState().run { copy(book = book.copy(coverPath = NO_COVER)) },
                            progress = { samplePlayerProgress },
                            onCollapse = {},
                            onPrimary = {},
                            onSeek = {},
                            onSkipBack = {},
                            onSkipForward = {},
                            onPreviousChapter = {},
                            onNextChapter = {},
                            onSpeedClick = {},
                            onChaptersClick = {},
                            onSeekToChapter = {},
                            onSleepTimerClick = {},
                            onGoToContributor = {},
                            onShowAuthorPicker = {},
                            onShowNarratorPicker = {},
                            onMenuItem = {},
                            onCardAction = {},
                            onRate = {},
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
    }

    private fun assertClearOfTheControls() {
        composeRule.onAllNodesWithText("Undo").assertCountEquals(1)
        val offer = composeRule.onNode(isTheOffer).assertIsDisplayed().getUnclippedBoundsInRoot()
        val screen = composeRule.onAllNodes(isRoot()).onFirst().getUnclippedBoundsInRoot()
        withClue("the offer $offer stands above the navigation bar of $screen") {
            (offer.bottom <= screen.bottom - BAR_DP.dp) shouldBe true
        }
        ["Previous chapter", "Pause", "Next chapter", "Skip forward 30 seconds", "Collapse player"].forEach { name ->
            val control = composeRule.onNodeWithContentDescription(name).assertIsDisplayed().getUnclippedBoundsInRoot()
            withClue("$name $control, the offer $offer, the screen $screen") {
                control.overlaps(offer) shouldBe false
                (control.top >= screen.top && control.bottom <= screen.bottom - BAR_DP.dp) shouldBe true
            }
        }
    }

    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    @Test
    fun `a small phone`() {
        show()
        assertClearOfTheControls()
    }

    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    @Test
    fun `a phone`() {
        show()
        assertClearOfTheControls()
    }

    @Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
    @Test
    fun `a phone on its side`() {
        show()
        assertClearOfTheControls()
    }

    @Config(qualifiers = "w1280dp-h800dp-land-xhdpi")
    @Test
    fun `a tablet`() {
        show()
        assertClearOfTheControls()
    }

    @Config(qualifiers = "w800dp-h1280dp-xhdpi")
    @Test
    fun `an upright tablet`() {
        show()
        assertClearOfTheControls()
    }

    @Config(qualifiers = "w673dp-h841dp-xxhdpi")
    @Test
    fun `half open on a table`() {
        show { px -> Fold(Posture.TABLETOP, IntRect(0, px(400), px(673), px(424))) }
        assertClearOfTheControls()
        (composeRule.onNode(isTheOffer).getUnclippedBoundsInRoot().top >= 424.dp) shouldBe true
    }

    @Config(qualifiers = "w841dp-h673dp-land-xxhdpi")
    @Test
    fun `half open like a book`() {
        show { px -> Fold(Posture.BOOK, IntRect(px(410), 0, px(431), px(673))) }
        assertClearOfTheControls()
        (composeRule.onNode(isTheOffer).getUnclippedBoundsInRoot().right <= 410.dp) shouldBe true
    }

    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    @Test
    fun `TalkBack announces it, and can press Undo and close it`() {
        show()
        composeRule
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and isTheOffer)
            .assertExists()
        composeRule.onNodeWithText("Undo").assertHasClickAction()
        composeRule.onNodeWithContentDescription("Dismiss").assertHasClickAction()
    }

    private companion object {
        val isTheOffer = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyDescendant(hasText(MESSAGE))
    }
}

private fun DpRect.overlaps(other: DpRect): Boolean = left < other.right && other.left < right && top < other.bottom && other.top < bottom
