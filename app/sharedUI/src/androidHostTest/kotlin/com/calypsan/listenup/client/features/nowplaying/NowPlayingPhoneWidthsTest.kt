package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The whole player at the widths phones have, held upright, at the default text size. */
@RunWith(RobolectricTestRunner::class)
class NowPlayingPhoneWidthsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun assertWholeTransport(state: PlayerUiState.Loaded) {
        composeRule.setContent {
            MaterialTheme {
                NowPlayingScreen(
                    state = state.run { copy(book = book.copy(coverPath = NO_COVER)) },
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
        val screen = composeRule.onRoot().getUnclippedBoundsInRoot()
        val previous = composeRule.onNodeWithContentDescription("Previous chapter").getUnclippedBoundsInRoot()
        val next = composeRule.onNodeWithContentDescription("Next chapter").getUnclippedBoundsInRoot()
        (previous.left >= screen.left && next.right <= screen.right) shouldBe true
        previous.top shouldBe next.top
    }

    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    @Test
    fun `a 360 dp phone, playing`() = assertWholeTransport(loadedPlayerState())

    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    @Test
    fun `a 360 dp phone, paused`() = assertWholeTransport(loadedPlayerState(phase = PlayerPhase.Paused, primary = PrimaryControl.Play))

    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    @Test
    fun `a 360 dp phone, buffering`() =
        assertWholeTransport(loadedPlayerState(phase = PlayerPhase.Buffering, primary = PrimaryControl.Busy))

    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    @Test
    fun `a 360 dp phone, a book without chapters`() =
        assertWholeTransport(loadedPlayerState(isWholeBook = true, canSkipToNextChapter = false))

    @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    @Test
    fun `a 320 dp phone`() = assertWholeTransport(loadedPlayerState())

    @Config(qualifiers = "w375dp-h812dp-xxhdpi")
    @Test
    fun `a 375 dp phone`() = assertWholeTransport(loadedPlayerState())

    @Config(qualifiers = "w383dp-h850dp-xxhdpi")
    @Test
    fun `a 383 dp phone`() = assertWholeTransport(loadedPlayerState())

    @Config(qualifiers = "w384dp-h854dp-xxhdpi")
    @Test
    fun `a 384 dp phone`() = assertWholeTransport(loadedPlayerState())

    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    @Test
    fun `a 411 dp phone`() = assertWholeTransport(loadedPlayerState())
}
