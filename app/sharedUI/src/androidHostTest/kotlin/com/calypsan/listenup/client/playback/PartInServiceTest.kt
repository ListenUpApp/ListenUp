package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val HALF_MS = TALES_LENGTH_MS / 2
private val first = story("first", startMs = 0, endMs = HALF_MS)
private val last = story("last", startMs = HALF_MS, endMs = TALES_LENGTH_MS)

/** A part of a book through the playback service: the player's queue decides which part it is, and nothing before it. */
@RunWith(RobolectricTestRunner::class)
class PartInServiceTest {
    @Test
    fun `the queue the app sends is the part it was prepared as`() =
        serviceSpec {
            playAs[TALES] = first
            appPlays(TALES)
            held shouldBe first
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
        }

    @Test
    fun `another part, sent while one plays, silences it first and keeps its last place`() =
        serviceSpec {
            playAs[TALES] = first
            appPlays(TALES)
            heard(5_000)
            val _ = happened()

            playAs[TALES] = last
            appPlays(TALES, PlaybackStart.At(last.startMs))
            held shouldBe last
            happened() shouldBe
                "pause, tales at 605000, queue af-tales at $HALF_MS, prepare, play, tales started $HALF_MS"
        }

    @Test
    fun `the same part, sent again while it plays, is not paused`() =
        serviceSpec {
            playAs[TALES] = first
            appPlays(TALES)
            val _ = happened()
            appPlays(TALES)
            held shouldBe first
            happened() shouldBe "queue af-tales at 600000, prepare, play"
        }

    @Test
    fun `a car that picks the book partway through a story goes on with that story, from its last saved place`() =
        serviceSpec {
            playAs[TALES] = first
            appPlays(TALES)
            heard(5_000)
            val _ = happened()

            // Nobody asks for the part again: it is what is loaded.
            playAs -= TALES
            carPicks(TALES)
            held shouldBe first
            happened() shouldBe "queue af-tales at 600000, prepare, play"
        }

    @Test
    fun `a car that picks the book once its story has ended starts that story over`() =
        serviceSpec {
            playAs[TALES] = last
            appPlays(TALES, PlaybackStart.At(TALES_LENGTH_MS - 1_000))
            heard(1_050)
            checkPartEnd()
            settle()
            player.isPlaying shouldBe false

            playAs -= TALES
            carPicks(TALES)
            held shouldBe last
            player.isPlaying shouldBe true
            player.placeMs shouldBe last.startMs
            rows.getValue(TALES).row.isFinished shouldBe false
        }

    @Test
    fun `a car that picks the book once a story in the middle of it has ended starts that story over`() =
        serviceSpec {
            playAs[TALES] = first
            appPlays(TALES, PlaybackStart.At(HALF_MS - 1_000))
            heard(1_050)
            checkPartEnd()
            settle()
            player.isPlaying shouldBe false

            playAs -= TALES
            carPicks(TALES)
            held shouldBe first
            player.isPlaying shouldBe true
            player.placeMs shouldBe first.startMs
        }

    @Test
    fun `a resumption after a reboot plays the part it was prepared as`() =
        serviceSpec {
            loadedBook = TALES
            playAs[TALES] = first
            headsetPlays()
            held shouldBe first
        }

    @Test
    fun `what was prepared and never sent changes nothing for a headset`() =
        serviceSpec {
            playAs[TALES] = first
            appPlays(TALES)
            headsetPauses()
            val _ = tracker.parts.prepared(TALES, last)

            headsetPlays()
            held shouldBe first
        }

    @Test
    fun `closed in the end credits, whose last report comes late, it finishes nothing`() =
        serviceSpec {
            playAs[TALES] = last
            appPlays(TALES, PlaybackStart.At(TALES_LENGTH_MS - 10_000))
            heard(5_000)
            appCloses()
            tracker.onPlaybackPaused(TALES, TALES_LENGTH_MS - 4_000, speed = 1f, durationMs = TALES_LENGTH_MS)
            settle()
            rows.getValue(TALES).row.isFinished shouldBe false
        }

    @Test
    fun `it stops at its end, and a headset's Play starts it over`() =
        serviceSpec {
            playAs[TALES] = first
            appPlays(TALES, PlaybackStart.At(HALF_MS - 1_000))
            heard(1_050)
            checkPartEnd()
            settle()
            player.isPlaying shouldBe false
            player.placeMs shouldBe first.stopMs

            headsetPlays()
            player.isPlaying shouldBe true
            player.placeMs shouldBe first.startMs
        }
}

private fun story(
    entryId: String,
    startMs: Long,
    endMs: Long,
) = PlayingPart(
    entryId = ReadingOrderEntryId(entryId),
    bookId = TALES,
    name = entryId,
    startMs = startMs,
    endMs = endMs,
    bookDurationMs = TALES_LENGTH_MS,
)
