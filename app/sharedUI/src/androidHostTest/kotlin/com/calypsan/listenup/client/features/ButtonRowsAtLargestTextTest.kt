package com.calypsan.listenup.client.features

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.ButtonGroupChoice
import com.calypsan.listenup.client.design.components.ConnectedSelectButtonGroup
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.features.bookdetail.components.ListenActionGroup
import com.calypsan.listenup.client.features.nowplaying.SleepTimerSheet
import com.calypsan.listenup.client.features.nowplaying.components.PlayerSettingsRow
import com.calypsan.listenup.client.features.nowplaying.components.PlayerTransport
import com.calypsan.listenup.client.features.nowplaying.loadedPlayerState
import com.calypsan.listenup.client.features.nowplaying.sleepSheetState
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.playback.SleepTimerState
import com.calypsan.listenup.client.presentation.bookdetail.PrimaryAction
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.LARGEST_FONT_SCALE
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Rows of buttons where their words need more room than there is: every button stays whole and in reach.
 * Material's own `ButtonGroup` throws once its buttons don't fit in one row, so rendering at all is half the test.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h1600dp")
@RunWith(RobolectricTestRunner::class)
class ButtonRowsAtLargestTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun show(
        width: Dp,
        fontScale: Float = LARGEST_FONT_SCALE,
        content: @Composable () -> Unit,
    ) = composeRule.setContent {
        AtFontScale(fontScale) {
            MaterialTheme { Box(Modifier.width(width).testTag(ROW)) { content() } }
        }
    }

    private fun assertEveryButtonInReach(
        count: Int,
        target: Dp = MinTouchTarget,
    ) {
        val row = composeRule.onNodeWithTag(ROW).getUnclippedBoundsInRoot()
        val inRow = composeRule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(ROW)))
        val buttons = List(inRow.fetchSemanticsNodes().size) { inRow[it].getUnclippedBoundsInRoot() }
        buttons shouldHaveSize count
        buttons.forEach { button ->
            withClue("$button in $row") {
                (button.left >= row.left - SLACK && button.right <= row.right + SLACK) shouldBe true
                (button.width >= target - SLACK && button.height >= target - SLACK) shouldBe true
            }
            withClue("$button lies over another of $buttons") {
                buttons.all { it === button || !it.overlaps(button) } shouldBe true
            }
        }
    }

    private fun DpRect.overlaps(other: DpRect) =
        left < other.right - SLACK && other.left < right - SLACK && top < other.bottom - SLACK && other.top < bottom - SLACK

    @Composable
    private fun BookActions(isLabelled: Boolean) =
        ListenActionGroup(
            primaryAction = PrimaryAction.UnavailableOffline,
            isPreparing = false,
            downloadStatus =
                BookDownloadStatus.InProgress(
                    bookId = "b1",
                    totalFiles = 3,
                    downloadingFiles = 0,
                    completedFiles = 0,
                    totalBytes = 1_288_490_189L,
                    downloadedBytes = 0L,
                ),
            isWaitingForWifi = true,
            downloadSizeBytes = 1_288_490_189L,
            supportsDownloads = true,
            canDownload = true,
            labelled = isLabelled,
            onPrimaryClick = {},
            onDownload = {},
            onPauseDownload = {},
            onCancelDownload = {},
            onRemoveDownload = {},
            onAddToShelf = {},
        )

    @Test
    fun `the book page's icon actions`() {
        show(PHONE) { BookActions(isLabelled = false) }
        assertEveryButtonInReach(3)
    }

    @Test
    fun `the book page's labelled actions on a narrow page`() {
        show(PHONE) { BookActions(isLabelled = true) }
        assertEveryButtonInReach(3)
    }

    @Config(qualifiers = "w600dp-h1600dp")
    @Test
    fun `the book page's labelled actions in a small tablet's hero`() {
        show(SMALL_TABLET_HERO) { BookActions(isLabelled = true) }
        assertEveryButtonInReach(3)
    }

    /** Every width around the one where the row begins to wrap: a wrong guess there is a crash. */
    @Config(qualifiers = "w1000dp-h1600dp")
    @Test
    fun `the book page's labelled actions at any width`() {
        var width by mutableStateOf(1000.dp)
        composeRule.setContent {
            MaterialTheme { Box(Modifier.width(width).testTag(ROW)) { BookActions(isLabelled = true) } }
        }
        while (width > PHONE) {
            assertEveryButtonInReach(3)
            width -= 7.dp
            composeRule.waitForIdle()
        }
    }

    @Test
    fun `more time for the sleep timer`() {
        composeRule.setContent {
            AtFontScale { MaterialTheme { RunningSleepSheet() } }
        }
        val extend = composeRule.onAllNodes(hasClickAction() and hasText("+", substring = true))
        extend.fetchSemanticsNodes() shouldHaveSize 3
        repeat(3) { index ->
            val button = extend[index].getUnclippedBoundsInRoot()
            withClue(button) { (button.left >= 0.dp && button.right <= PHONE && button.height >= MinTouchTarget) shouldBe true }
        }
    }

    @Composable
    private fun RunningSleepSheet() =
        SleepTimerSheet(
            state =
                sleepSheetState(
                    timer =
                        SleepTimerState.Active(
                            SleepTimerMode.Duration(30),
                            remainingMs = 1_421_000,
                            totalMs = 1_800_000,
                            startedAt = 0,
                        ),
                ),
            onSetTimer = {},
            onCancelTimer = {},
            onExtendTimer = {},
            onKeepListening = {},
            onDismiss = {},
        )

    @Composable
    private fun Settings() =
        PlayerSettingsRow(
            speed = 1.25f,
            sleepTimer =
                SleepTimerState.Active(
                    SleepTimerMode.Duration(120),
                    remainingMs = 7_199_000,
                    totalMs = 7_200_000,
                    startedAt = 0,
                ),
            sleepCountdownMs = { 7_199_000 },
            showsChapters = true,
            onSpeedClick = {},
            onSleepClick = {},
            onChaptersClick = {},
        )

    @Test
    fun `the player's settings`() {
        show(PLAYER_ON_PHONE) { Settings() }
        assertEveryButtonInReach(3)
    }

    @Test
    fun `the player's settings just under the size that wraps them`() {
        show(PLAYER_ON_PHONE, fontScale = 1.45f) { Settings() }
        assertEveryButtonInReach(3)
    }

    @Test
    fun `the player's transport on a narrow phone`() = assertTransportOnOneRow(PLAYER_ON_PHONE)

    @Test
    fun `the player's transport on a common phone`() = assertTransportOnOneRow(PLAYER_ON_COMMON_PHONE)

    private fun assertTransportOnOneRow(width: Dp) {
        show(width) {
            PlayerTransport(
                state = loadedPlayerState(phase = PlayerPhase.Playing),
                onPrimary = {},
                onSkipBack = {},
                onSkipForward = {},
                onPreviousChapter = {},
                onNextChapter = {},
            )
        }
        assertEveryButtonInReach(5, target = DRAWN)
        val [first, last] = ["Previous chapter", "Next chapter"].map { composeRule.onNodeWithContentDescription(it) }
        first.getUnclippedBoundsInRoot().top shouldBe last.getUnclippedBoundsInRoot().top
    }

    @Test
    fun `a connected choice`() {
        show(PHONE) {
            ConnectedSelectButtonGroup(
                choices =
                    ["Publication order", "Chronological order", "Recommended order"]
                        .map { ButtonGroupChoice(value = it, label = it) },
                selected = "Publication order",
                onSelect = {},
                groupLabel = "Order",
            )
        }
        assertEveryButtonInReach(3, target = DRAWN)
    }

    private companion object {
        const val ROW = "row"
        val PHONE = 320.dp

        /** A narrow phone inside the player's margins. */
        val PLAYER_ON_PHONE = 272.dp

        /** A 360 dp phone inside the player's margins. */
        val PLAYER_ON_COMMON_PHONE = 312.dp
        val SMALL_TABLET_HERO = 560.dp

        /** What Material draws of an icon or toggle button; the target around it is larger. */
        val DRAWN = 40.dp
        val SLACK = 0.5.dp
    }
}
