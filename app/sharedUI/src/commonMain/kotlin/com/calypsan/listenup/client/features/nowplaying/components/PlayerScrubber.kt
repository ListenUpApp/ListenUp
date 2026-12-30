package com.calypsan.listenup.client.features.nowplaying.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.calypsan.listenup.client.design.components.PlaybackSlider
import com.calypsan.listenup.client.features.nowplaying.leftMs
import com.calypsan.listenup.client.features.nowplaying.morph.MorphPart
import com.calypsan.listenup.client.features.nowplaying.morph.morphAnchor
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.player.MorphEnd
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_left
import org.jetbrains.compose.resources.stringResource

/**
 * Now Playing's chapter-scoped scrubber: [PlaybackSlider] over elapsed · −remaining.
 *
 * [progress] is a deferred lambda so the 4 Hz position tick recomposes only this leaf, never the player chrome
 * around it (cover, title, transport), which reads nothing from it.
 *
 * @param progress Deferred read of the fast-changing playback progress.
 * @param isPlaying Audio is advancing: the track waves.
 * @param isBusy When true (a stall, or a problem card), the scrubber holds still and takes no seek.
 * @param part The part of the book that plays, for how much of it is left, between the times.
 * @param onSeek Called once, on release, with the chapter fraction to seek to.
 */
@Composable
fun PlayerScrubber(
    progress: () -> PlayerProgress,
    isPlaying: Boolean,
    isBusy: Boolean,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    part: PlayingPart? = null,
) {
    val p = progress()
    PlaybackSlider(
        fraction = p.chapterFraction,
        elapsedMs = p.chapterPositionMs,
        durationMs = p.chapterDurationMs,
        isPlaying = isPlaying,
        onSeek = onSeek,
        enabled = !isBusy,
        modifier = modifier,
        between = part?.let { stringResource(Res.string.part_left, shortDuration(it.leftMs(p))) },
        trackModifier = Modifier.morphAnchor(MorphEnd.NowPlaying, MorphPart.Line),
    )
}
