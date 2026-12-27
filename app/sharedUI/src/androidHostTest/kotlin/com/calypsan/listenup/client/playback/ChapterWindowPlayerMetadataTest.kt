package com.calypsan.listenup.client.playback

import androidx.media3.common.MediaMetadata
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.playback.TimelineFileInput
import com.calypsan.listenup.client.localization.SystemStrings
import com.calypsan.listenup.core.BookId
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the system media card reads from the session (spec §5.7): Android 13+ draws the shade and
 * lock-screen player from the session's metadata, so the book, the chapter with its time left, and the
 * author must be there, not only in the notification's own text.
 */
@RunWith(RobolectricTestRunner::class)
class ChapterWindowPlayerMetadataTest {
    private val timeline =
        PlaybackTimeline.build(
            bookId = BookId("way-of-kings"),
            files = [TimelineFileInput("af-1", "book.m4b", "m4b", 9_000_000L, 1L, null, "https://s/1")],
        )

    private val bookMetadata =
        MediaMetadata
            .Builder()
            .setTitle("The Way of Kings")
            .setArtist("Brandon Sanderson")
            .setAlbumTitle("The Stormlight Archive")
            .build()

    private val chapters =
        (1..75).map { number ->
            Chapter(
                id = "c$number",
                title = if (number == 6) "Bridge Four" else "Chapter $number",
                duration = 100_000L,
                startTime = (number - 1) * 100_000L,
            )
        }

    private fun presented(
        chapters: List<Chapter>,
        positionMs: Long,
        part: PlayingPart? = null,
    ): MediaMetadata {
        val fake = FakeExoPlayer(stubbedPosition = positionMs, stubbedMetadata = bookMetadata)
        val wrapper =
            ChapterWindowPlayer(
                player = fake,
                chaptersProvider = { chapters },
                timelineProvider = { timeline },
                strings = { SystemStrings.ENGLISH_FALLBACK },
                playingPart = { part },
            )
        return wrapper.mediaMetadata
    }

    @Test
    fun `the card names the book, then the chapter and its time left, by the author`() {
        // 9 s into chapter 6 (500 s .. 600 s): 91 s left reads "1m".
        val metadata = presented(chapters, positionMs = 509_000L)

        assertEquals("The Way of Kings", metadata.title?.toString())
        assertEquals("Bridge Four · 1m left", metadata.artist?.toString())
        assertEquals("Brandon Sanderson", metadata.albumTitle?.toString())
        assertEquals(6, metadata.trackNumber)
        assertEquals(75, metadata.totalTrackCount)
    }

    @Test
    fun `a chapter shown as its part's header has its name and no track number, and the next one counts past it`() {
        val marked = chapters.mapIndexed { i, chapter -> if (i == 5) chapter.copy(partTitle = "Bridge Four") else chapter }

        val merged = presented(marked, positionMs = 509_000L)
        assertEquals("Bridge Four · 1m left", merged.artist?.toString())
        assertEquals(null, merged.trackNumber)
        assertEquals(null, merged.totalTrackCount)

        val next = presented(marked, positionMs = 609_000L)
        assertEquals(6, next.trackNumber)
        assertEquals(74, next.totalTrackCount)
    }

    @Test
    fun `a part goes by its own name`() {
        val metadata = presented(chapters, positionMs = 509_000L, part = part(startMs = 500_000L, endMs = 700_000L))

        assertEquals("The Snow Queen", metadata.title?.toString())
        assertEquals("Bridge Four · 1m left", metadata.artist?.toString())
    }

    @Test
    fun `a chapterless book reads Whole book, with no track number`() {
        val metadata = presented([], positionMs = 0L)

        assertEquals("The Way of Kings", metadata.title?.toString())
        assertEquals("Whole book · 2h 30m left", metadata.artist?.toString())
        assertEquals(null, metadata.trackNumber)
    }
}
