package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A book that is no part of anything, through the playback service: what the player is told and what is saved. */
@RunWith(RobolectricTestRunner::class)
class OrdinaryBookInServiceTest {
    @Test
    fun `played by the app, paused and played again`() =
        serviceSpec {
            appPlays(TALES)
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
            heard(5_000)
            happened() shouldBe ""
            app.pause()
            settle()
            happened() shouldBe "pause, tales at 605000"
            app.play()
            settle()
            happened() shouldBe "play, tales started 605000"
        }

    @Test
    fun `paused and played by a headset`() =
        serviceSpec {
            appPlays(TALES)
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
            heard(5_000)
            happened() shouldBe ""
            headsetPauses()
            happened() shouldBe "pause, tales at 605000"
            headsetPlays()
            happened() shouldBe "play, tales started 605000"
        }

    @Test
    fun `played after a reboot, by a headset with nothing in the player`() =
        serviceSpec {
            loadedBook = TALES
            headsetPlays()
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
            heard(5_000)
            happened() shouldBe ""
        }

    @Test
    fun `picked in a car while it plays`() =
        serviceSpec {
            appPlays(TALES)
            heard(5_000)
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
            carPicks(TALES)
            happened() shouldBe "queue af-tales at 600000, prepare, play"
            heard(5_000)
            happened() shouldBe ""
        }

    @Test
    fun `picked in a car in place of another`() =
        serviceSpec {
            appPlays(TALES)
            heard(5_000)
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
            carPicks(NOVEL)
            happened() shouldBe "pause, tales at 605000, queue af-novel at 600000, prepare, play, novel started 600000"
            heard(5_000)
            happened() shouldBe ""
        }

    @Test
    fun `opened in the app in place of another`() =
        serviceSpec {
            appPlays(TALES)
            heard(5_000)
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
            appPlays(NOVEL)
            happened() shouldBe "pause, tales at 605000, queue af-novel at 600000, prepare, play, novel started 600000"
        }

    @Test
    fun `whose stream breaks`() =
        serviceSpec {
            appPlays(TALES)
            heard(5_000)
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
            player.breaks()
            settle()
            happened() shouldBe "tales at 605000, tales at 605000"
            heard(2_000)
            happened() shouldBe "prepare, tales started 607000, play"
        }

    @Test
    fun `heard to its end, and played again by a headset`() =
        serviceSpec {
            appPlays(TALES)
            heard(5_000)
            val _ = happened()
            player.ends()
            settle()
            happened() shouldBe "tales finished, tales finished"
            headsetPlays()
            happened() shouldBe "seek 0, tales restarted 0, tales started 0, play"
        }

    @Test
    fun `of several chapters, heard to its end, and played again by a headset`() =
        serviceSpec {
            val half = TALES_LENGTH_MS / 2
            chapters.value =
                [
                    Chapter(id = "ch-1", title = "One", duration = half, startTime = 0),
                    Chapter(id = "ch-2", title = "Two", duration = half, startTime = half),
                ]
            appPlays(TALES)
            heard(5_000)
            player.ends()
            settle()
            val _ = happened()
            headsetPlays()
            happened() shouldBe "seek 0, tales restarted 0, tales started 0, play"
        }

    @Test
    fun `paused in its end credits, and played again`() =
        serviceSpec {
            appPlays(TALES)
            heard(TALES_LENGTH_MS - 630_000)
            val _ = happened()
            headsetPauses()
            happened() shouldBe "pause, tales finished"
            headsetPlays()
            happened() shouldBe "play, tales started 7170000"
        }

    @Test
    fun `finished, and started again by the app`() =
        serviceSpec {
            rows.getValue(TALES).markFinished()
            appPlays(TALES, PlaybackStart.At(0))
            happened() shouldBe "queue af-tales at 0, prepare, play, tales restarted 0, tales started 0"
        }

    @Test
    fun `closed while it plays`() =
        serviceSpec {
            appPlays(TALES)
            heard(5_000)
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000"
            appCloses()
            happened() shouldBe "stop, tales at 605000, clear"
        }

    @Test
    fun `closed while it is paused`() =
        serviceSpec {
            appPlays(TALES)
            heard(5_000)
            headsetPauses()
            happened() shouldBe "queue af-tales at 600000, prepare, play, tales started 600000, pause, tales at 605000"
            appCloses()
            happened() shouldBe "stop, clear"
        }
}
