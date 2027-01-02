package com.calypsan.listenup.client.playback

import androidx.media3.common.Player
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
 * Demonstrates, against the real [ChapterWindowPlayer], why book coordinates must never be sent
 * to the session player — the production defect behind [AutoRewindSeeker].
 *
 * ## What this reproduces
 *
 * On 2026-08-05 a listener resumed a single-file audiobook after a ~56 minute pause at book
 * position 2_980_000 ms, inside a chapter running 2_782_000..3_155_000 ms. The 5 s rung of
 * [autoRewindMs] applied, so the actuator asked for 2_975_000 ms — and playback jumped forward to
 * the start of the *next* chapter. The recorded listening span shows exactly that: +177 s of
 * content in 2 s of wall clock, landing on the chapter boundary.
 *
 * The cause is not a bug in this class — the reinterpretation below is precisely its job, and is
 * correct for the system surfaces (Auto, notification, lock screen) it presents to. The bug was
 * aiming a book-coordinate seek at it. This test pins the hazard so the reinterpretation is
 * visible in a test rather than only in a KDoc paragraph, and so anyone tempted to route a
 * book-relative seek through the session player meets it here first.
 *
 * ## Note on testability
 *
 * [ChapterWindowPlayer]'s KDoc long claimed it could not be constructed in this source set for
 * want of a real `Looper`. That is not true under Robolectric, which this lane has: `FakeExoPlayer`
 * returns `Looper.getMainLooper()`, and `SimpleBasePlayer`'s constructor is satisfied. The claim is
 * corrected in that KDoc.
 */
@RunWith(RobolectricTestRunner::class)
class ChapterWindowPlayerSeekTest {
    private val chapterStartMs = 2_782_000L
    private val nextChapterStartMs = 3_155_000L
    private val bookPositionMs = 2_980_000L

    /** Single-file m4b — the shape that makes the coordinate confusion maximally wrong. */
    private val timeline =
        PlaybackTimeline.build(
            bookId = BookId("zen-mind"),
            files = [TimelineFileInput("af-1", "book.m4b", "m4b", 5_000_000L, 1L, null, "https://s/1")],
        )

    private val chapters =
        [
            Chapter(id = "ch-8", title = "Bowing", duration = 488_000L, startTime = 2_294_000L),
            Chapter(id = "ch-9", title = "Nothing Special", duration = 373_000L, startTime = chapterStartMs),
            Chapter(id = "ch-10", title = "Part 2: Right Attitude", duration = 156_000L, startTime = nextChapterStartMs),
        ]

    private fun wrapperOver(
        fake: Player,
        bookChapters: List<Chapter> = chapters,
        part: PlayingPart? = null,
    ) = ChapterWindowPlayer(
        player = fake,
        chaptersProvider = { bookChapters },
        timelineProvider = { timeline },
        strings = { SystemStrings.ENGLISH_FALLBACK },
        playingPart = { part },
    )

    private fun seekableFake() =
        FakeExoPlayer(
            stubbedPosition = bookPositionMs,
            stubbedMediaItemIndex = 0,
            availableCommands =
                Player.Commands
                    .Builder()
                    .addAll(Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                    .build(),
        )

    @Test
    fun `a book-coordinate seek aimed at the session wrapper lands on the next chapter boundary`() {
        val fake = seekableFake()
        val wrapper = wrapperOver(fake)

        // Exactly what the pre-fix actuator did: resolve the rewound BOOK position through the
        // timeline, then seek the session player with it.
        val rewound = timeline.resolve(bookPositionMs - 5_000L)
        wrapper.seekTo(rewound.mediaItemIndex, rewound.positionInFileMs)

        // The wrapper read 2_975_000 as a position WITHIN the current chapter, clamped it to the
        // chapter's 373 s length, and turned a 5-second step back into a jump to the next chapter.
        assertEquals(
            "book-coordinate seek through the chapter wrapper must be shown clamping to the window end",
            [0 to nextChapterStartMs],
            fake.seekCalls,
        )
    }

    @Test
    fun `the same rewind aimed at the transport player lands five seconds back`() {
        val fake = seekableFake()
        val transport = TransportOver(fake, bookPositionMs)

        val _ = AutoRewindSeeker(transport) { timeline }.seekBack(5_000L)

        assertEquals([0 to bookPositionMs - 5_000L], fake.seekCalls)
    }

    @Test
    fun `a chapter-relative seek through the wrapper is still interpreted chapter-relatively`() {
        val fake = seekableFake()
        val wrapper = wrapperOver(fake)

        // 60 s into the current chapter — the coordinate space a system surface's seek bar speaks.
        wrapper.seekTo(0, 60_000L)

        assertEquals([0 to chapterStartMs + 60_000L], fake.seekCalls)
    }

    @Test
    fun `next at the last chapter leaves the position where it was`() {
        // 45 s into "Part 2: Right Attitude", the last chapter.
        val fake = seekableFakeAt(nextChapterStartMs + 45_000L)
        val wrapper = wrapperOver(fake)

        wrapper.seekToNext()

        assertEquals(emptyList<Pair<Int, Long>>(), fake.seekCalls)
        assertEquals(false, wrapper.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
    }

    @Test
    fun `previous within 3 s of a chapter's start goes to the chapter before, past 3 s restarts`() {
        val early = seekableFakeAt(chapterStartMs + 2_000L)
        wrapperOver(early).seekToPrevious()
        assertEquals([0 to 2_294_000L], early.seekCalls)

        val late = seekableFakeAt(chapterStartMs + 5_000L)
        wrapperOver(late).seekToPrevious()
        assertEquals([0 to chapterStartMs], late.seekCalls)
    }

    @Test
    fun `a chapterless book offers no previous, and a previous that arrives anyway moves nothing`() {
        val fake = seekableFakeAt(bookPositionMs)
        val wrapper = wrapperOver(fake, bookChapters = [])

        assertEquals(false, wrapper.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertEquals(false, wrapper.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        wrapper.seekToPrevious()
        assertEquals(emptyList<Pair<Int, Long>>(), fake.seekCalls)
    }

    @Test
    fun `a chaptered book always offers previous, which restarts chapter 1`() {
        assertEquals(true, wrapperOver(seekableFakeAt(2_294_000L + 1_000L)).isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
    }

    @Test
    fun `next in the last chapter of a part goes to its end, also where the book has no next chapter`() {
        val part = part(startMs = chapterStartMs, endMs = nextChapterStartMs)
        val fake = seekableFakeAt(chapterStartMs + 10_000L)
        wrapperOver(fake, part = part).seekToNext()
        assertEquals([0 to part.stopMs], fake.seekCalls)

        val last = part(startMs = nextChapterStartMs, endMs = nextChapterStartMs + 156_000L)
        val inLast = seekableFakeAt(nextChapterStartMs + 10_000L)
        wrapperOver(inLast, part = last).seekToNext()
        assertEquals([0 to last.stopMs], inLast.seekCalls)
    }

    @Test
    fun `previous at the start of a part stays there`() {
        val fake = seekableFakeAt(chapterStartMs + 1_000L)
        wrapperOver(fake, part = part(startMs = chapterStartMs, endMs = nextChapterStartMs)).seekToPrevious()
        assertEquals([0 to chapterStartMs], fake.seekCalls)
    }

    @Test
    fun `play at the end of a part starts it over, and anywhere else goes on`() {
        val part = part(startMs = chapterStartMs, endMs = nextChapterStartMs)
        val ended = seekableFakeAt(part.stopMs)
        wrapperOver(ended, part = part).play()
        assertEquals([0 to chapterStartMs], ended.seekCalls)
        assertEquals(true, ended.playWhenReady)

        val paused = seekableFakeAt(part.stopMs - 5_000L)
        wrapperOver(paused, part = part).play()
        assertEquals(emptyList<Pair<Int, Long>>(), paused.seekCalls)
    }

    @Test
    fun `the default position of a part that has ended is its start`() {
        val part = part(startMs = chapterStartMs - 60_000L, endMs = nextChapterStartMs)
        val ended = seekableFakeAt(part.stopMs)
        wrapperOver(ended, part = part).seekToDefaultPosition()
        assertEquals([0 to part.startMs], ended.seekCalls)
    }

    @Test
    fun `play once the audio ran out short of a part's end starts it over too`() {
        val part = part(startMs = chapterStartMs - 60_000L, endMs = nextChapterStartMs)
        val short = seekableFakeAt(part.stopMs - 3_000L, playbackState = Player.STATE_ENDED)
        wrapperOver(short, part = part).play()
        assertEquals([0 to part.startMs], short.seekCalls)

        val asked = seekableFakeAt(part.stopMs - 3_000L, playbackState = Player.STATE_ENDED)
        wrapperOver(asked, part = part).seekToDefaultPosition()
        assertEquals([0 to part.startMs], asked.seekCalls)
    }

    @Test
    fun `a book that has ended starts over from its beginning, not from its last chapter`() {
        val played = seekableFakeAt(timeline.totalDurationMs, playbackState = Player.STATE_ENDED)
        wrapperOver(played).play()
        assertEquals([0 to 0L], played.seekCalls)
        assertEquals(true, played.playWhenReady)

        val asked = seekableFakeAt(timeline.totalDurationMs, playbackState = Player.STATE_ENDED)
        wrapperOver(asked).seekToDefaultPosition()
        assertEquals([0 to 0L], asked.seekCalls)
    }

    @Test
    fun `the default position of a book that has not ended is the start of its chapter, and play just goes on`() {
        val asked = seekableFakeAt(bookPositionMs)
        wrapperOver(asked).seekToDefaultPosition()
        assertEquals([0 to chapterStartMs], asked.seekCalls)

        val paused = seekableFakeAt(bookPositionMs)
        wrapperOver(paused).play()
        assertEquals(emptyList<Pair<Int, Long>>(), paused.seekCalls)
    }

    @Test
    fun `a skip from a headset stays inside the part`() {
        val part = part(startMs = chapterStartMs, endMs = nextChapterStartMs)
        val early = seekableFakeAt(chapterStartMs + 5_000L)
        wrapperOver(SkipIntervalPlayer(early, { 30_000L }, { 10_000L }, { 2f }), part = part).seekBack()
        assertEquals([0 to part.startMs], early.seekCalls)

        val late = seekableFakeAt(nextChapterStartMs - 5_000L)
        wrapperOver(SkipIntervalPlayer(late, { 30_000L }, { 10_000L }, { 2f }), part = part).seekForward()
        assertEquals([0 to part.stopMs], late.seekCalls)
    }

    private fun seekableFakeAt(
        positionMs: Long,
        playbackState: Int = Player.STATE_IDLE,
    ) = FakeExoPlayer(
        stubbedPosition = positionMs,
        stubbedPlaybackState = playbackState,
        stubbedMediaItemIndex = 0,
        availableCommands =
            Player.Commands
                .Builder()
                .addAll(
                    Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
                    Player.COMMAND_SEEK_BACK,
                    Player.COMMAND_SEEK_FORWARD,
                ).build(),
    )
}

/** Minimal [PlaybackTransport] over a fake, for the contrast case above. */
private class TransportOver(
    private val player: Player,
    private val bookPositionMs: Long,
) : PlaybackTransport {
    override fun activeTransportPlayer(): Player = player

    override fun bookRelativePositionMs(): Long = bookPositionMs

    override fun playingPart(): PlayingPart? = null

    override fun applyResumeSpeed(speed: Float) = Unit
}
