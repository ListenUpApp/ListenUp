package com.calypsan.listenup.client.playback

import android.os.Looper
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.playback.TimelineFileInput
import com.calypsan.listenup.client.localization.SystemStrings
import com.calypsan.listenup.core.BookId
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

private const val STATED_MS = 2_000L

/** The end of a part at the end of a file, and what comes after it, on the player Android really uses. Nothing polls it. */
@RunWith(RobolectricTestRunner::class)
class PartGoesOnTest {
    @Test
    fun `it stops at its end`() = stopsAfterAFileOf(STATED_MS)

    @Test
    fun `it stops at its end when its file is shorter than the book says`() = stopsAfterAFileOf(STATED_MS - 50)

    @Test
    fun `a part of several files plays past the end of the first, and stops at its own`() {
        val rig = TwoFilesRig(STATED_MS - 50)
        try {
            val both = part(startMs = 0, endMs = STATED_MS + STATED_MS / 2)
            rig.playing = both
            rig.player.seekTo(0, STATED_MS - 500)
            rig.player.play()
            rig.runUntil { rig.player.currentMediaItemIndex == 1 && rig.player.currentPosition > 200 }
            rig.player.playWhenReady shouldBe true
            rig.runUntil { !rig.player.playWhenReady }
            rig.bookRelativePositionMs() shouldBe both.stopMs
        } finally {
            rig.player.release()
        }
    }

    @Test
    fun `the book itself plays past the end of a file`() {
        val rig = TwoFilesRig(STATED_MS - 50)
        try {
            rig.playing = null
            rig.player.seekTo(0, STATED_MS - 500)
            rig.player.play()
            rig.runUntil { rig.player.currentMediaItemIndex == 1 && rig.player.currentPosition > 200 }
            rig.player.playWhenReady shouldBe true
        } finally {
            rig.player.release()
        }
    }

    @Test
    fun `it plays the next file`() = goesOnAfterAFileOf(STATED_MS)

    @Test
    fun `it plays the next file when the first is shorter than the book says`() = goesOnAfterAFileOf(STATED_MS - 50)

    @Test
    fun `a headset's Play starts the part over`() = startsOverAfterAFileOf(STATED_MS)

    @Test
    fun `a headset's Play starts the part over when its file is shorter than the book says`() = startsOverAfterAFileOf(STATED_MS - 50)

    @Test
    fun `a headset's Play goes on with the book itself from the end of such a file`() {
        val rig = TwoFilesRig(STATED_MS - 50)
        try {
            rig.playing = null
            rig.player.seekTo(0, STATED_MS - 1)
            rig.runUntil { rig.player.playbackState == Player.STATE_READY }
            rig.session.play()
            rig.runUntil { rig.player.currentMediaItemIndex == 1 && rig.player.currentPosition > 200 }
        } finally {
            rig.player.release()
        }
    }

    @Test
    fun `a pause further on than the player guessed the file to be long is no end`() {
        val rig = TwoFilesRig(STATED_MS)
        try {
            val pausedPastItsGuess =
                object : ForwardingPlayer(rig.player) {
                    override fun getDuration(): Long = 1_000

                    override fun getCurrentPosition(): Long = 1_400
                }
            pausedPastItsGuess.placeIn(rig.timeline, rig.playing) shouldBe 1_400
        } finally {
            rig.player.release()
        }
    }

    private fun stopsAfterAFileOf(fileMs: Long) {
        val rig = TwoFilesRig(fileMs)
        try {
            rig.player.seekTo(0, STATED_MS - 500)
            rig.player.play()
            rig.runUntil { !rig.player.playWhenReady }
            // Where the player put the seek to the end is known a moment later.
            rig.runUntil { rig.player.playbackState == Player.STATE_READY && !rig.player.isLoading }
            rig.player.currentMediaItemIndex shouldBe 0
            rig.bookRelativePositionMs() shouldBe STATED_MS - 1
            // Left alone, the player goes on to the end of the next file, which is as long as this one.
            rig.heardOfTheNextFileMs shouldBeLessThan STATED_MS / 4
        } finally {
            rig.player.release()
        }
    }

    private fun startsOverAfterAFileOf(fileMs: Long) {
        val rig = TwoFilesRig(fileMs)
        try {
            rig.player.seekTo(0, STATED_MS - 500)
            rig.player.play()
            rig.runUntil { !rig.player.playWhenReady }

            rig.session.play()
            rig.runUntil { rig.player.isPlaying }
            rig.player.currentMediaItemIndex shouldBe 0
            rig.player.currentPosition shouldBeLessThan STATED_MS / 2
        } finally {
            rig.player.release()
        }
    }

    private fun goesOnAfterAFileOf(fileMs: Long) {
        val rig = TwoFilesRig(fileMs)
        try {
            rig.player.seekTo(0, STATED_MS - 500)
            rig.player.play()
            rig.runUntil { !rig.player.playWhenReady }
            rig.player.currentMediaItemIndex shouldBe 0

            rig.playing = null
            rig.player.seekTo(0, STATED_MS - 1)
            rig.player.play()
            rig.runUntil { rig.player.currentMediaItemIndex == 1 && rig.player.currentPosition > 200 }
            rig.player.isPlaying shouldBe true
        } finally {
            rig.player.release()
        }
    }
}

private class TwoFilesRig(
    firstFileMs: Long,
) : PlaybackTransport {
    var playing: PlayingPart? = part(startMs = 0, endMs = STATED_MS)
    val player: ExoPlayer = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
    val timeline =
        PlaybackTimeline.build(
            bookId = BookId("winter-tales"),
            files =
                [
                    TimelineFileInput("af-1", "1.mp3", "mp3", STATED_MS, 1L, null, "https://s/1"),
                    TimelineFileInput("af-2", "2.mp3", "mp3", STATED_MS, 1L, null, "https://s/2"),
                ],
        )

    var heardOfTheNextFileMs = 0L
        private set

    /** What a headset, the lock screen and a car see of the player. */
    val session =
        ChapterWindowPlayer(
            player = player,
            chaptersProvider = { [] },
            timelineProvider = { timeline },
            strings = { SystemStrings.ENGLISH_FALLBACK },
            playingPart = { playing },
        )
    private val partEnd =
        PartEnd(
            transport = this,
            timeline = { timeline },
            wakeAt = player::wakeAt,
            publish = {},
            movedAtRest = { _, _ -> },
        )

    init {
        player.addListener(partEnd)
        val files: List<MediaSource> =
            [SilenceMediaSource(firstFileMs * 1_000), SilenceMediaSource(STATED_MS * 1_000)]
        player.setMediaSources(files)
        player.prepare()
    }

    /** Lets time pass until [isReached]. */
    fun runUntil(isReached: () -> Boolean) {
        repeat(3_000) {
            shadowOf(Looper.getMainLooper()).idle()
            if (player.currentMediaItemIndex == 1) heardOfTheNextFileMs = maxOf(heardOfTheNextFileMs, player.currentPosition)
            if (isReached()) return
            ShadowSystemClock.advanceBy(Duration.ofMillis(10))
            // The player works on a thread of its own.
            Thread.sleep(1)
        }
        error("still at ${bookRelativePositionMs()}, playing: ${player.isPlaying}, error: ${player.playerError?.errorCodeName ?: "none"}")
    }

    override fun activeTransportPlayer(): Player = player

    override fun bookRelativePositionMs(): Long = player.placeIn(timeline, playing)

    override fun playingPart(): PlayingPart? = playing

    override fun applyResumeSpeed(speed: Float) = Unit
}
