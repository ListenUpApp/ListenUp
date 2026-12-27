package com.calypsan.listenup.client.playback

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/** A player that reports everything as Media3's own do, and makes no sound: a test says how far it has got. */
internal class SilentPlayer(
    private val fileMs: Long,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    /** What it was told, in order. */
    val told = mutableListOf<String>()

    /** Where it is in its file. */
    var placeMs = 0L

    private var queue: List<MediaItem> = []
    private var queues = 0
    private var isWanted = false
    private var isReady = false
    private var isOver = false
    private var speed = 1f
    private var failure: PlaybackException? = null

    override fun getState(): State =
        State
            .Builder()
            .setAvailableCommands(
                Player.Commands
                    .Builder()
                    .addAllCommands()
                    .build(),
            ).setPlaylist(
                queue.mapIndexed { index, item ->
                    MediaItemData
                        .Builder("$queues-$index")
                        .setMediaItem(item)
                        .setDurationUs(fileMs * 1_000)
                        .setIsSeekable(true)
                        .build()
                },
            ).setCurrentMediaItemIndex(if (queue.isEmpty()) C.INDEX_UNSET else 0)
            .setContentPositionMs { placeMs }
            .setPlaybackParameters(PlaybackParameters(speed))
            .setPlayWhenReady(isWanted, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(
                when {
                    !isReady || queue.isEmpty() -> Player.STATE_IDLE
                    isOver -> Player.STATE_ENDED
                    else -> Player.STATE_READY
                },
            )
            .setPlayerError(failure)
            .build()

    /** The network goes, and takes the sound with it. */
    fun breaks() {
        isReady = false
        failure = PlaybackException("network", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        invalidateState()
    }

    /** The audio has run out. */
    fun ends() {
        placeMs = fileMs
        isOver = true
        invalidateState()
    }

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        queue = mediaItems
        queues++
        isOver = false
        placeMs = startPositionMs.coerceAtLeast(0L)
        return told("queue ${mediaItems.joinToString { it.mediaId }} at $placeMs")
    }

    override fun handleRemoveMediaItems(
        fromIndex: Int,
        toIndex: Int,
    ): ListenableFuture<*> {
        queue = []
        placeMs = 0L
        return told("clear")
    }

    override fun handlePrepare(): ListenableFuture<*> {
        isReady = true
        failure = null
        return told("prepare")
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        isWanted = playWhenReady
        return told(if (playWhenReady) "play" else "pause")
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        placeMs = positionMs.coerceAtLeast(0L)
        isOver = false
        return told("seek $placeMs")
    }

    override fun handleStop(): ListenableFuture<*> {
        isReady = false
        return told("stop")
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        speed = playbackParameters.speed
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()

    private fun told(what: String): ListenableFuture<*> {
        told += what
        return Futures.immediateVoidFuture()
    }

    /** This player where an [ExoPlayer] is wanted. What only that can do does nothing. */
    fun asExoPlayer(): ExoPlayer =
        Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            if (!method.declaringClass.isInstance(this)) return@newProxyInstance null
            try {
                method.invoke(this, *args.orEmpty())
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as ExoPlayer
}
