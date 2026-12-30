package com.calypsan.listenup.client.features.nowplaying.components

import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.presentation.player.MorphElement
import com.calypsan.listenup.client.features.nowplaying.morph.morphReveal
import com.calypsan.listenup.client.presentation.player.MorphEnd
import com.calypsan.listenup.client.features.nowplaying.morph.morphAnchor
import com.calypsan.listenup.client.features.nowplaying.morph.MorphPart
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.PlayMorphButton
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.player_mini_busy_a11y
import listenup.composeapp.generated.resources.player_next_chapter
import listenup.composeapp.generated.resources.player_np_previous_chapter_hint
import listenup.composeapp.generated.resources.player_pause
import listenup.composeapp.generated.resources.player_play
import listenup.composeapp.generated.resources.player_previous_chapter
import listenup.composeapp.generated.resources.player_skip_backward
import listenup.composeapp.generated.resources.player_skip_forward
import org.jetbrains.compose.resources.stringResource

/** The tonal skip buttons' side. */
private val SkipSize = 56.dp

private val Gap = 8.dp

private val TightGap = 4.dp

/** Previous, back, forward and Next. */
private const val SMALL_BUTTONS = 4

/** The sizes the five controls take. */
private data class TransportSizes(
    val play: Dp,
    val skip: Dp,
    val gap: Dp,
)

/** The controls' own sizes where the five fit side by side in [width], else the largest that do. */
private fun transportSizesIn(
    width: Dp,
    playSize: Dp,
): TransportSizes {
    val full = MinTouchTarget * 2 + SkipSize * 2 + playSize + Gap * SMALL_BUTTONS
    if (full <= width) return TransportSizes(play = playSize, skip = SkipSize, gap = Gap)
    val left = width - (MinTouchTarget + TightGap) * SMALL_BUTTONS
    return TransportSizes(
        play = left.coerceIn(MinTouchTarget, playSize),
        skip = MinTouchTarget,
        gap = TightGap,
    )
}

/**
 * Now Playing's transport: one row of Previous · back N · play · forward N · Next, a little smaller where a narrow
 * phone has no room for it. Previous is enabled in every
 * chapter and says it restarts the chapter first, but is off in a chapterless book; Next is off at the last chapter. The skips keep their slots in every state
 * and are disabled while there is no settled position, so the row never re-flows under the thumb.
 */
@Suppress("LongParameterList") // one callback per control the board draws
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlayerTransport(
    state: PlayerUiState.Loaded,
    onPrimary: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    modifier: Modifier = Modifier,
    playSize: Dp = 96.dp,
) {
    val settings = state.settings
    val hint = stringResource(Res.string.player_np_previous_chapter_hint)
    val haptics = LocalHaptics.current
    val previous = {
        haptics.press()
        onPreviousChapter()
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val sizes = transportSizesIn(width = maxWidth, playSize = playSize)
        // Not a ButtonGroup: that one crashes when its buttons don't fit in one row, as on a narrow phone.
        Row(
            horizontalArrangement = Arrangement.spacedBy(sizes.gap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            IconButton(
                onClick = previous,
                // A chapterless book has no previous: it would only jump to 0:00.
                enabled = state.canSkipToPreviousChapter,
                shapes = IconButtonDefaults.shapes(),
                modifier =
                    Modifier.morphReveal(MorphElement.TransportSides).semantics {
                        onClick(label = hint) {
                            previous()
                            true
                        }
                    },
            ) { Icon(ListenUpIcons.SkipPreviousFilled, stringResource(Res.string.player_previous_chapter)) }
            FilledTonalIconButton(
                onClick = {
                    haptics.press()
                    onSkipBack()
                },
                enabled = state.showsSkipBack,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.morphReveal(MorphElement.TransportSides).size(sizes.skip),
            ) {
                Icon(
                    SkipGlyphs.backward(settings.skipBackSec),
                    stringResource(Res.string.player_skip_backward, settings.skipBackSec),
                )
            }
            // A stall keeps the shape it settled in: no flicker from the pause square to the round play.
            var lastChecked by remember { mutableStateOf(state.primary == PrimaryControl.Pause) }
            val checked = morphCheckedFor(state.primary, lastChecked)
            SideEffect { lastChecked = checked }
            PlayMorphButton(
                isPlaying = checked,
                isBusy = state.primary == PrimaryControl.Busy,
                playLabel = stringResource(Res.string.player_play),
                pauseLabel = stringResource(Res.string.player_pause),
                busyLabel = stringResource(Res.string.player_mini_busy_a11y),
                onClick = onPrimary,
                size = sizes.play,
                modifier = Modifier.morphAnchor(MorphEnd.NowPlaying, MorphPart.Play),
            )
            FilledTonalIconButton(
                onClick = {
                    haptics.press()
                    onSkipForward()
                },
                enabled = state.showsSkipBack,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.morphReveal(MorphElement.TransportSides).size(sizes.skip),
            ) {
                Icon(
                    SkipGlyphs.forward(settings.skipForwardSec),
                    stringResource(Res.string.player_skip_forward, settings.skipForwardSec),
                )
            }
            IconButton(
                onClick = {
                    haptics.press()
                    onNextChapter()
                },
                enabled = state.canSkipToNextChapter,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.morphReveal(MorphElement.TransportSides),
            ) { Icon(ListenUpIcons.SkipNextFilled, stringResource(Res.string.player_next_chapter)) }
        }
    }
}

/**
 * Whether the play button is drawn checked (the playing square): Pause is, Play and every way out are not, and a stall
 * ([PrimaryControl.Busy]) keeps [lastChecked], the shape it settled in. Pure.
 */
internal fun morphCheckedFor(
    primary: PrimaryControl,
    lastChecked: Boolean,
): Boolean =
    when (primary) {
        PrimaryControl.Busy -> lastChecked

        PrimaryControl.Pause -> true

        PrimaryControl.Play,
        PrimaryControl.Retry,
        PrimaryControl.ListenAgain,
        PrimaryControl.SignIn,
        PrimaryControl.OpenInbox,
        PrimaryControl.Close,
        PrimaryControl.TapToPlay,
        -> false
    }
