package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableFloatStateOf
import com.calypsan.listenup.client.features.nowplaying.morph.drivesSheet
import com.calypsan.listenup.client.presentation.player.MorphMode
import com.calypsan.listenup.client.presentation.player.MorphEnd
import com.calypsan.listenup.client.presentation.player.BackPreviewWeight
import com.calypsan.listenup.client.features.nowplaying.morph.dragToClose
import androidx.compose.ui.graphics.Color
import com.calypsan.listenup.client.presentation.player.MiniPlayerLines
import com.calypsan.listenup.client.presentation.player.MiniPlayerLine
import com.calypsan.listenup.client.features.nowplaying.morph.morphSheetLayer
import com.calypsan.listenup.client.features.nowplaying.morph.morphSheet
import com.calypsan.listenup.client.features.nowplaying.morph.LocalPlayerMorph
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import com.calypsan.listenup.client.design.components.StandingOfferInPlayer
import com.calypsan.listenup.client.design.components.standingOfferClearance
import com.calypsan.listenup.client.presentation.player.MorphElement
import com.calypsan.listenup.client.features.nowplaying.morph.morphReveal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.motion.PredictiveBackEdgeMargin
import com.calypsan.listenup.client.design.motion.predictiveBackPreview
import com.calypsan.listenup.client.design.util.BackGestureEdge
import com.calypsan.listenup.client.design.util.PlatformPredictiveBackHandler
import com.calypsan.listenup.client.foldable.LocalFold
import com.calypsan.listenup.client.presentation.player.PlayerCardAction
import com.calypsan.listenup.client.presentation.player.PlayerMenuItem
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.player_now_playing
import org.jetbrains.compose.resources.stringResource

/**
 * Full screen Now Playing view.
 *
 * Hosts the screen-level chrome — predictive-back dismissal and drag-to-dismiss — then dispatches
 * the body to an adaptive layout ([nowPlayingLayout]): [TabletopNowPlaying]
 * split at the hinge on a foldable half open on a table, [WideNowPlaying] on wide or short windows
 * and in book posture, and [CompactNowPlaying] everywhere else. Under each is room for the offer that stands
 * ([StandingOfferInPlayer]), such as Undo after Play next.
 *
 * @param onSeekToChapter Play from the chapter at this zero-based index: a row of the wide layout's chapter panel.
 * @param onChapterPanelShown Whether the wide layout's chapter panel is on screen, each time that changes.
 */
@Suppress("LongMethod", "LongParameterList")
@Composable
fun NowPlayingScreen(
    state: PlayerUiState.Loaded,
    progress: () -> PlayerProgress,
    onCollapse: () -> Unit,
    onPrimary: () -> Unit,
    onSeek: (Float) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSpeedClick: () -> Unit,
    onChaptersClick: () -> Unit,
    onSeekToChapter: (Int) -> Unit,
    onSleepTimerClick: () -> Unit,
    onGoToContributor: (String) -> Unit,
    onShowAuthorPicker: () -> Unit,
    onShowNarratorPicker: () -> Unit,
    onMenuItem: (PlayerMenuItem) -> Unit,
    onCardAction: (PlayerCardAction) -> Unit,
    onRate: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onChapterPanelShown: (Boolean) -> Unit = {},
) {
    // Predictive back: track the gesture's progress and edge to preview the dismissal — Material's
    // full-screen preview (predictiveBackPreview), which shrinks and drifts but never fades.
    val backProgress = remember { Animatable(0f) }
    var backEdge by remember { mutableStateOf(BackGestureEdge.None) }
    // Gate the handler until the screen has fully entered composition. The composable is
    // reachable during the AnimatedVisibility enter-transition, so enabling immediately would
    // let a back gesture fire before the screen is presented, creating a jarring mid-slide
    // dismiss. Flipping `presented` on the first composition frame is the lightest safe guard.
    var presented by remember { mutableStateOf(false) }
    val morph = LocalPlayerMorph.current
    var sheetWidthPx by remember { mutableFloatStateOf(0f) }
    val edgeMarginPx = with(LocalDensity.current) { PredictiveBackEdgeMargin.toPx() }
    LaunchedEffect(Unit) { presented = true }
    PlatformPredictiveBackHandler(enabled = presented) { gesture ->
        var committed = false
        try {
            gesture.collect { frame ->
                backEdge = frame.edge
                backProgress.snapTo(frame.progress)
            }
            committed = true
            val handsToMorph = morph?.let { it.entryMotion == EntryMotion.Morph && it.mode == MorphMode.Morph } == true
            if (morph != null && handsToMorph) {
                // The morph runs from the shrunken player into the bar: the preview becomes its weight, and the
                // close writes the destination when it lands.
                val preview =
                    predictiveBackPreview(
                        progress = backProgress.value,
                        edge = backEdge,
                        widthPx = sheetWidthPx,
                        edgeMarginPx = edgeMarginPx,
                    )
                morph.backPreview = BackPreviewWeight(preview.scale, preview.translationX, preview.cornerFraction)
                backProgress.snapTo(0f)
                morph.animateTo(MorphEnd.Bar)
            } else {
                onCollapse()
            }
        } finally {
            // Gesture abandoned (the progress flow ends in cancellation) — rewind the dismissal
            // animation, NonCancellable so the rewind still runs inside the cancelled handler. On
            // commit the screen is already exiting, so progress is intentionally left as-is to
            // avoid a scale pop mid exit-transition.
            if (!committed) withContext(NonCancellable) { backProgress.snapTo(0f) }
        }
    }

    // The corners the sheet rounds toward as the back preview shrinks it off the window's edges.
    val backPreviewCorner = MaterialTheme.shapes.extraLarge.topStart
    val fold = LocalFold.current
    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val layout = nowPlayingLayout(windowSizeClass, fold)
    val offerRoom = standingOfferClearance()
    val nowPlaying = stringResource(Res.string.player_now_playing)
    val surfaceColour = MaterialTheme.colorScheme.surface
    val barColour =
        if (sheetStartsTinted(state)) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }

    Surface(
        modifier =
            modifier
                .fillMaxSize()
                .onSizeChanged { sheetWidthPx = it.width.toFloat() }
                .semantics { paneTitle = nowPlaying }
                .graphicsLayer {
                    val preview =
                        predictiveBackPreview(
                            progress = backProgress.value,
                            edge = backEdge,
                            widthPx = size.width,
                            edgeMarginPx = PredictiveBackEdgeMargin.toPx(),
                        )
                    // A committed back hands its preview to the morph, which weighs it away as it lands.
                    val carried = morph?.takeIf { it.backPreview != BackPreviewWeight.None && it.drivesSheet }
                    val weight =
                        carried?.let { it.backPreview.at(it.progress) }
                            ?: BackPreviewWeight(preview.scale, preview.translationX, preview.cornerFraction)
                    translationX = weight.translationX
                    scaleX = weight.scale
                    scaleY = weight.scale
                    shape = RoundedCornerShape(backPreviewCorner.toPx(size, this) * weight.cornerFraction)
                    clip = weight.cornerFraction > 0f
                    // The back preview stays opaque, so the page beneath never shows through the player.
                    alpha = preview.alpha
                }.morphSheetLayer(morph, barColour = barColour, surfaceColour = surfaceColour)
                .morphSheet()
                // The morph's drag-to-close where Now Playing morphs; wide windows fade through and do not drag. Switched
                // by `enabled`, not attached and removed, so a change of window mid-close cannot strand it.
                .then(
                    if (morph != null) {
                        Modifier.dragToClose(morph, enabled = morph.entryMotion == EntryMotion.Morph)
                    } else {
                        Modifier
                    },
                ),
        // The sheet draws its own colour (morphSheetLayer), which runs from the bar's while it morphs.
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        when (layout) {
            NowPlayingLayout.Tabletop -> {
                TabletopNowPlaying(
                    state = state,
                    progress = progress,
                    // nowPlayingLayout only answers Tabletop when the fold has bounds.
                    hingeBounds = requireNotNull(fold.hingeBounds),
                    onCollapse = onCollapse,
                    onPrimary = onPrimary,
                    onSeek = onSeek,
                    onSkipBack = onSkipBack,
                    onSkipForward = onSkipForward,
                    onPreviousChapter = onPreviousChapter,
                    onNextChapter = onNextChapter,
                    onSpeedClick = onSpeedClick,
                    onSleepClick = onSleepTimerClick,
                    onChaptersClick = onChaptersClick,
                    onGoToContributor = onGoToContributor,
                    onShowAuthorPicker = onShowAuthorPicker,
                    onShowNarratorPicker = onShowNarratorPicker,
                    onMenuItem = onMenuItem,
                    onCardAction = onCardAction,
                    onRate = onRate,
                    modifier = Modifier.padding(bottom = offerRoom),
                )
            }

            NowPlayingLayout.SideBySide -> {
                WideNowPlaying(
                    state = state,
                    progress = progress,
                    onCollapse = onCollapse,
                    onPrimary = onPrimary,
                    onSeek = onSeek,
                    onSkipBack = onSkipBack,
                    onSkipForward = onSkipForward,
                    onPreviousChapter = onPreviousChapter,
                    onNextChapter = onNextChapter,
                    onSpeedClick = onSpeedClick,
                    onSleepClick = onSleepTimerClick,
                    onChaptersClick = onChaptersClick,
                    onSeekToChapter = onSeekToChapter,
                    onGoToContributor = onGoToContributor,
                    onShowAuthorPicker = onShowAuthorPicker,
                    onShowNarratorPicker = onShowNarratorPicker,
                    onMenuItem = onMenuItem,
                    onCardAction = onCardAction,
                    onRate = onRate,
                    onChapterPanelShown = onChapterPanelShown,
                    offerRoom = offerRoom,
                )
            }

            NowPlayingLayout.Stacked -> {
                CompactNowPlaying(
                    state = state,
                    progress = progress,
                    onCollapse = onCollapse,
                    onPrimary = onPrimary,
                    onSeek = onSeek,
                    onSkipBack = onSkipBack,
                    onSkipForward = onSkipForward,
                    onPreviousChapter = onPreviousChapter,
                    onNextChapter = onNextChapter,
                    onSpeedClick = onSpeedClick,
                    onSleepClick = onSleepTimerClick,
                    onChaptersClick = onChaptersClick,
                    onGoToContributor = onGoToContributor,
                    onShowAuthorPicker = onShowAuthorPicker,
                    onShowNarratorPicker = onShowNarratorPicker,
                    onMenuItem = onMenuItem,
                    onCardAction = onCardAction,
                    onRate = onRate,
                    offerRoom = offerRoom,
                )
            }
        }
        val isUnderCover =
            layout == NowPlayingLayout.SideBySide && offerStandsUnderCover(windowSizeClass, fold)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    ),
            contentAlignment = if (isUnderCover) Alignment.BottomStart else Alignment.BottomCenter,
        ) {
            StandingOfferInPlayer(
                Modifier
                    .then(if (isUnderCover) Modifier.fillMaxWidth(0.5f).padding(end = PaneGap / 2) else Modifier)
                    .morphReveal(MorphElement.Settings),
            )
        }
    }
}

/** Whether the bar Now Playing rises out of is tinted for a problem, so the sheet starts from `errorContainer`. Pure. */
internal fun sheetStartsTinted(state: PlayerUiState.Loaded): Boolean =
    (MiniPlayerLines.of(state) as? MiniPlayerLine.Problem)?.isTinted == true
