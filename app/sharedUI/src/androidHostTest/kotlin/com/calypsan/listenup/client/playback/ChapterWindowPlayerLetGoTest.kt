package com.calypsan.listenup.client.playback

import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.playback.TimelineFileInput
import com.calypsan.listenup.client.localization.SystemStrings
import com.calypsan.listenup.core.BookId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Closing a book lets go of it through the session's player, which shows a book of many files as one chapter. Clearing
 * that one item would leave the other files behind for a headset's Play, so the manager forgets the book first.
 */
@RunWith(RobolectricTestRunner::class)
class ChapterWindowPlayerLetGoTest {
    private val files = (1..3).map { TimelineFileInput("af-$it", "$it.mp3", "mp3", 600_000L, 1L, null, "https://s/$it") }
    private var timeline: PlaybackTimeline? = PlaybackTimeline.build(bookId = BookId("book"), files = files)

    private val exoPlayer =
        ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build().apply {
            setMediaItems(files.map { MediaItem.fromUri("https://s/${it.audioFileId}") })
        }

    private val sessionPlayer =
        ChapterWindowPlayer(
            player = exoPlayer,
            chaptersProvider = { [] },
            timelineProvider = { timeline },
            strings = { SystemStrings.ENGLISH_FALLBACK },
            playingPart = { null },
        )

    @After
    fun release() {
        exoPlayer.release()
    }

    @Test
    fun `letting go of a book the manager has forgotten empties every file`() {
        assertEquals(1, sessionPlayer.mediaItemCount)

        timeline = null
        sessionPlayer.letGoOfBook()

        assertEquals(0, exoPlayer.mediaItemCount)
    }
}
