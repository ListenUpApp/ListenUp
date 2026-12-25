package com.calypsan.listenup.client.playback

import androidx.media3.common.Player

/**
 * Play/pause bookkeeping for the Cast transport, and nothing else.
 *
 * Deliberately not the full [LocalPlayerListener]: that one's error handling acts on the *local*
 * ExoPlayer captured in its `onPlayerError`, so attaching it to the cast player would
 * recover the wrong player on a receiver-side failure.
 */
internal class CastPlaybackListener(
    private val bookkeeper: PlaybackBookkeeper,
) : Player.Listener {
    override fun onIsPlayingChanged(isPlaying: Boolean) =
        bookkeeper.handleIsPlayingChanged(TransportSource.CAST, isPlaying)

    override fun onPlayWhenReadyChanged(
        playWhenReady: Boolean,
        reason: Int,
    ) {
        if (!playWhenReady) bookkeeper.listenBroken(TransportSource.CAST)
    }
}
