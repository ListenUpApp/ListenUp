package com.calypsan.listenup.client.playback

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.playback.TimelineFileInput
import com.calypsan.listenup.core.BookId
import io.kotest.matchers.shouldBe
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

private const val STATED_MS = 2_000L

/** A part that ended with its file goes on as the book, on the player Android really uses. */
@RunWith(RobolectricTestRunner::class)
class PartGoesOnTest {
    @Test
    fun `it plays the next file`() = goesOnAfterAFileOf(STATED_MS)

    @Test
    fun `it plays the next file when the first is shorter than the book says`() = goesOnAfterAFileOf(STATED_MS - 50)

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
    private val timeline =
        PlaybackTimeline.build(
            bookId = BookId("winter-tales"),
            files =
                [
                    TimelineFileInput("af-1", "1.mp3", "mp3", STATED_MS, 1L, null, "https://s/1"),
                    TimelineFileInput("af-2", "2.mp3", "mp3", STATED_MS, 1L, null, "https://s/2"),
                ],
        )
    private val partEnd = PartEnd(this, timeline = { timeline }, wakeAt = { _, _, _ -> {} }, publish = {})

    init {
        player.addListener(partEnd)
        val files: List<MediaSource> =
            [SilenceMediaSource(firstFileMs * 1_000), SilenceMediaSource(STATED_MS * 1_000)]
        player.setMediaSources(files)
        player.prepare()
    }

    /** Lets time pass, with the position polled as the service does, until [isReached]. */
    fun runUntil(isReached: () -> Boolean) {
        repeat(3_000) {
            shadowOf(Looper.getMainLooper()).idle()
            partEnd.check()
            if (isReached()) return
            ShadowSystemClock.advanceBy(Duration.ofMillis(10))
            // The player works on a thread of its own.
            Thread.sleep(1)
        }
        error("still at ${bookRelativePositionMs()}, playing: ${player.isPlaying}, error: ${player.playerError?.errorCodeName ?: "none"}")
    }

    override fun activeTransportPlayer(): Player = player

    override fun bookRelativePositionMs(): Long = timeline.toBookPosition(player.currentMediaItemIndex, player.currentPosition)

    override fun playingPart(): PlayingPart? = playing

    override fun applyResumeSpeed(speed: Float) = Unit
}
