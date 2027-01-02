package com.calypsan.listenup.client.playback

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline

/**
 * Keeps the player inside the part of the book it plays, whoever moves it: a headset, the lock screen, a car or the app.
 * It listens to the local player, which wakes it at the end of the part. A Cast receiver can't, so while casting only
 * [check] sees the end, as often as the position is polled.
 *
 * @property wakeAt asks the local player to call back when it plays past a place, and answers how to call that off.
 * @property publish tells the app where the player is: while paused, nothing else does.
 * @property movedAtRest a paused player was moved to the end of the part, or away from it. No pause follows to say so.
 */
internal class PartEnd(
    private val transport: PlaybackTransport,
    private val timeline: () -> PlaybackTimeline?,
    private val wakeAt: (mediaItemIndex: Int, positionInFileMs: Long, onReached: () -> Unit) -> (() -> Unit),
    private val publish: (bookPositionMs: Long) -> Unit,
    private val movedAtRest: (part: PlayingPart, bookPositionMs: Long) -> Unit,
) : Player.Listener {
    private var callOff: (() -> Unit)? = null

    /**
     * Stops at the end of the part once the player has got there, and brings it back from before the start: a television's
     * own controls move a receiver anywhere in the book.
     */
    fun check() {
        val part = transport.playingPart() ?: return
        val positionMs = transport.bookRelativePositionMs()
        when {
            part.isAtEnd(positionMs) -> {
                stopAtTheEndOf(part)
            }

            part.isBefore(positionMs) -> {
                seekTo(part.startMs)
                publish(part.startMs)
            }
        }
    }

    /** Ends the part that plays, with nothing more of it to hear. Answers which it was, or null when the book itself plays. */
    fun end(): PlayingPart? = transport.playingPart()?.also(::stopAtTheEndOf)

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) return
        watchForTheEnd()
        check()
    }

    override fun onTimelineChanged(
        timeline: Timeline,
        reason: Int,
    ) = watchForTheEnd()

    /**
     * A seek that would leave the part goes to its nearest end instead. A file shorter than the book says is over before
     * the player gets to where it is woken, so the change to the next file is looked at too.
     */
    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) check()
        if (reason != Player.DISCONTINUITY_REASON_SEEK) return
        val part = transport.playingPart() ?: return
        val positionMs = transport.bookRelativePositionMs()
        val withinMs = part.clamp(positionMs)
        val isAtRest = transport.activeTransportPlayer()?.playWhenReady == false
        val isAtEnd = part.isAtEnd(withinMs)
        if (withinMs != positionMs) seekTo(withinMs)
        publish(withinMs)
        if (isAtRest && isAtEnd != wasAtTheEndOf(part, oldPosition)) movedAtRest(part, withinMs)
        if (isAtEnd) pause() else watchForTheEnd()
    }

    private fun wasAtTheEndOf(
        part: PlayingPart,
        position: Player.PositionInfo,
    ): Boolean =
        timeline()?.let { part.isAtEnd(it.toBookPosition(position.mediaItemIndex, position.positionMs)) } == true

    /** The audio is over. A part that ends there rests at its end like any other, where Play finds it. */
    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState != Player.STATE_ENDED || transport.activeTransportPlayer()?.playWhenReady != true) return
        transport.playingPart()?.let(::stopAtTheEndOf)
    }

    /** The silence comes first: what was heard ends where it was heard. */
    private fun stopAtTheEndOf(part: PlayingPart) {
        pause()
        if (transport.bookRelativePositionMs() != part.stopMs) seekTo(part.stopMs)
        publish(part.stopMs)
    }

    private fun pause() {
        transport.activeTransportPlayer()?.takeIf { it.playWhenReady }?.pause()
    }

    private fun watchForTheEnd() {
        callOff?.invoke()
        val end = transport.playingPart()?.let { part -> timeline()?.resolve(part.stopMs) }
        callOff = end?.let { wakeAt(it.mediaItemIndex, it.positionInFileMs, ::check) }
    }

    private fun seekTo(bookPositionMs: Long) {
        val target = timeline()?.resolve(bookPositionMs) ?: return
        transport.activeTransportPlayer()?.seekTo(target.mediaItemIndex, target.positionInFileMs)
    }
}

/** Asks the player to call [onReached] as it plays past that place, and answers how to call that off. */
internal fun ExoPlayer.wakeAt(
    mediaItemIndex: Int,
    positionInFileMs: Long,
    onReached: () -> Unit,
): () -> Unit {
    if (mediaItemIndex >= mediaItemCount) return {}
    val message =
        createMessage { _, _ -> onReached() }
            .setLooper(Looper.getMainLooper())
            .setPosition(mediaItemIndex, positionInFileMs)
            .setDeleteAfterDelivery(false)
            .send()
    return { message.cancel() }
}
