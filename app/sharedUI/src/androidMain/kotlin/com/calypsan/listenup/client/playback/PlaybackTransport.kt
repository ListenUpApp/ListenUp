package com.calypsan.listenup.client.playback

import androidx.media3.common.Player
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline

/**
 * The playback state a session callback needs from the service that owns the players.
 *
 * Deliberately small. [ListenUpSessionCallback] handles browse, search, voice and custom
 * commands — none of which own a player — but its transport commands have to act on whichever
 * player is actually producing audio, in the right coordinate space. Naming that dependency as an
 * interface (rather than reaching into the service) is what lets the callback be tested with a
 * fake, which the `inner class` it replaced could not be.
 */
internal interface PlaybackTransport {
    /**
     * The player actually producing audio right now — the cast player while casting, otherwise the
     * raw local ExoPlayer.
     *
     * Never the session player: that is [ChapterWindowPlayer], a chapter-scoped presentation
     * wrapper whose indices and positions are chapter-relative. Transport commands resolved
     * against it would silently compute in the wrong coordinate space.
     */
    fun activeTransportPlayer(): Player?

    /**
     * Current position in book-relative coordinates — the sum of prior file durations plus the
     * offset into the current file, not the file-relative `player.currentPosition`.
     */
    fun bookRelativePositionMs(): Long

    /** The part of the book that plays, which no command leaves, or null when the book itself does. */
    fun playingPart(): PlayingPart?

    /**
     * Applies a resume playback speed to the local player.
     *
     * Deliberately the local player rather than [activeTransportPlayer] — resume speed is a
     * local-playback concern, and preserving that distinction is why this rides the seam instead
     * of being reimplemented against the transport player.
     */
    fun applyResumeSpeed(speed: Float)
}

/** The nearest place to [bookPositionMs] that a command may move to: inside the part that plays, if one does. */
internal fun PlaybackTransport.withinPart(bookPositionMs: Long): Long =
    playingPart()?.clamp(bookPositionMs) ?: bookPositionMs

/**
 * Where the player is in the book of [timeline], of which it plays [part], or all of it when that is null.
 *
 * A file can be shorter than the book says. A part that ends with such a file comes to rest where the file really ends,
 * which is short of the part's own end, yet nothing more of the part is left to hear: it is at its end there. Only a
 * player at rest is read so, because the length of some files is a guess, and the sound can run past it.
 */
internal fun Player.placeIn(
    timeline: PlaybackTimeline,
    part: PlayingPart?,
): Long {
    val placeMs = timeline.toBookPosition(currentMediaItemIndex, currentPosition)
    if (part == null || playWhenReady || !isAtTheEndOfItsFile()) return placeMs
    val file = timeline.files.getOrNull(currentMediaItemIndex) ?: return placeMs
    return if (part.isAtEnd(file.startOffsetMs + file.durationMs)) maxOf(placeMs, part.stopMs) else placeMs
}

/**
 * The player takes a seek past the end of a file to its last millisecond. Further on than the file is long, the length was
 * a guess, and there may be more to hear. An unknown length is not above zero.
 */
private fun Player.isAtTheEndOfItsFile(): Boolean = duration > 0 && currentPosition in duration - 1..duration
