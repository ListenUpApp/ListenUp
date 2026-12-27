package com.calypsan.listenup.web.playback

import com.calypsan.listenup.client.playback.AudioSegment
import com.calypsan.listenup.client.playback.PlaybackState
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.comparables.shouldBeBetween
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.w3c.dom.url.URL

private const val FILE_MS = 1_500L
private const val BOOK_MS = FILE_MS * 2
private const val PART_START_MS = 300L

/** The end of a part inside the first file, and one where the first file ends. */
private const val INSIDE_THE_FILE_MS = 1_000L

/** Shorter than the browser's own reports of the place are apart: a stop that waited for those would be later. */
private const val EXACT_MS = 60L

/** Longer than either file has left to play once a part has stopped. */
private const val STAYS_STOPPED_MS = 800L

/** Long enough for the element to make a move. */
private const val LANDS_MS = 200L

/** Decoders round. */
private const val TOLERANCE_MS = 150L

/** The browser's player stops at the end of the part it plays, and plays a book itself to its end as ever. */
class HtmlAudioPlayerPartEndTest :
    FunSpec({

        test("a part stops at its end, between two of the browser's reports, and stays there") {
            withPlayer(part = partTo(INSIDE_THE_FILE_MS)) {
                player.seekTo(PART_START_MS)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.awaitState(PlaybackState.Paused)
                player.positionMs.value shouldBe INSIDE_THE_FILE_MS - 1

                delay(STAYS_STOPPED_MS)
                player.isPaused shouldBe true
                furthestMs shouldBeLessThanOrEqual INSIDE_THE_FILE_MS + EXACT_MS
            }
        }

        test("at twice the speed it stops as exactly") {
            withPlayer(part = partTo(INSIDE_THE_FILE_MS)) {
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.setSpeed(2f)
                player.awaitState(PlaybackState.Paused)
                player.positionMs.value shouldBe INSIDE_THE_FILE_MS - 1
                furthestMs shouldBeLessThanOrEqual INSIDE_THE_FILE_MS + 2 * EXACT_MS
            }
        }

        test("a move back while it plays puts the stop off") {
            withPlayer(part = partTo(INSIDE_THE_FILE_MS)) {
                player.seekTo(700L)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.seekTo(0L)
                delay(500)
                player.state.value shouldBe PlaybackState.Playing
                player.awaitState(PlaybackState.Paused)
                player.positionMs.value shouldBe INSIDE_THE_FILE_MS - 1
            }
        }

        test("a part that ends where its file ends doesn't start the next file") {
            withPlayer(part = partTo(FILE_MS)) {
                player.seekTo(INSIDE_THE_FILE_MS)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.awaitState(PlaybackState.Paused)
                delay(STAYS_STOPPED_MS)
                player.state.value shouldBe PlaybackState.Paused
                player.positionMs.value shouldBe FILE_MS - 1
                furthestMs shouldBeLessThanOrEqual FILE_MS + EXACT_MS
            }
        }

        test("a part plays on into the file it ends in") {
            withPlayer(part = partTo(FILE_MS + 500)) {
                player.seekTo(INSIDE_THE_FILE_MS)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.awaitState(PlaybackState.Paused)
                player.positionMs.value shouldBe FILE_MS + 499
            }
        }

        test("the last part of a book rests at its end like any other") {
            withPlayer(part = partTo(BOOK_MS)) {
                player.seekTo(FILE_MS + 700)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.awaitState(PlaybackState.Paused)
                player.positionMs.value shouldBe BOOK_MS - 1
            }
        }

        test("Play at the end of a part starts it over") {
            withPlayer(part = partTo(INSIDE_THE_FILE_MS)) {
                player.seekTo(700L)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.awaitState(PlaybackState.Paused)

                player.play()
                player.positionMs.value shouldBe PART_START_MS
                player.awaitState(PlaybackState.Playing)
            }
        }

        test("Play at the end of a part starts it over too when its file is shorter than the book says") {
            withPlayer(part = partTo(FILE_MS), missingMs = 40L) {
                player.seekTo(INSIDE_THE_FILE_MS)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.awaitState(PlaybackState.Paused)
                delay(LANDS_MS)
                player.positionMs.value shouldBe FILE_MS - 1

                player.play()
                player.positionMs.value shouldBe PART_START_MS
                player.awaitState(PlaybackState.Playing)
            }
        }

        test("a part that goes on as the book plays past the end it had") {
            withPlayer(part = partTo(INSIDE_THE_FILE_MS)) {
                player.seekTo(700L)
                player.play()
                player.awaitState(PlaybackState.Playing)
                part = null
                player.awaitState(PlaybackState.Ended)
                player.positionMs.value.shouldBeBetween(BOOK_MS - TOLERANCE_MS, BOOK_MS + TOLERANCE_MS)
            }
        }

        // A file is seldom exactly as long as the book says it is. Shorter, the player stands at its very end.
        [0L, 40L].forEach { missingMs ->
            test("a part that ended with its file, $missingMs ms short, goes on as the book with the next file") {
                withPlayer(part = partTo(FILE_MS), missingMs = missingMs) {
                    player.seekTo(INSIDE_THE_FILE_MS)
                    player.play()
                    player.awaitState(PlaybackState.Playing)
                    player.awaitState(PlaybackState.Paused)

                    part = null
                    lowestMs = Long.MAX_VALUE
                    player.seekTo(FILE_MS - 1)
                    // The move has landed: an element that knows it stands at its end would start its file over.
                    delay(LANDS_MS)
                    player.play()
                    player.awaitState(PlaybackState.Ended)
                    lowestMs shouldBeGreaterThanOrEqual FILE_MS - TOLERANCE_MS
                    furthestMs shouldBeGreaterThanOrEqual BOOK_MS - TOLERANCE_MS
                }
            }
        }

        test("a part that ended with its file plays from the place the listener moved back to in the book") {
            withPlayer(part = partTo(FILE_MS), missingMs = 40L) {
                player.seekTo(INSIDE_THE_FILE_MS)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.awaitState(PlaybackState.Paused)

                part = null
                player.seekTo(500L)
                player.play()
                player.awaitState(PlaybackState.Playing)
                player.positionMs.value.shouldBeBetween(500L - TOLERANCE_MS, 500L + TOLERANCE_MS)
            }
        }

        test("a player that is let go of asks for the part no more") {
            var isGone = false
            val file = silentSegment(FILE_MS)
            val player =
                HtmlAudioPlayer(
                    playingPart = {
                        isGone shouldBe false
                        partTo(INSIDE_THE_FILE_MS)
                    },
                )
            player.load([file])
            player.play()
            player.awaitState(PlaybackState.Playing)

            isGone = true
            player.releasePlayer()
            player.state.value shouldBe PlaybackState.Idle
            URL.revokeObjectURL(file.url)
        }

        test("the book itself plays through its files to the end, and Play starts it from the beginning") {
            withPlayer(part = null) {
                player.seekTo(INSIDE_THE_FILE_MS)
                player.play()
                player.awaitState(PlaybackState.Ended)
                player.positionMs.value.shouldBeBetween(BOOK_MS - TOLERANCE_MS, BOOK_MS + TOLERANCE_MS)

                player.play()
                player.positionMs.value shouldBe 0L
                player.awaitState(PlaybackState.Playing)
            }
        }
    })

/** A player with a book of two silent files, played as [part] or as itself. */
private class PlayerWithParts(
    var part: PlayingPart?,
    missingMs: Long,
    scope: CoroutineScope,
) {
    /** The first file is [missingMs] shorter than the book says it is. */
    val files: List<AudioSegment> =
        [
            silentSegment(FILE_MS - missingMs).copy(durationMs = FILE_MS),
            silentSegment(FILE_MS, offsetMs = FILE_MS),
        ]
    val player = HtmlAudioPlayer(playingPart = { part })

    /** The furthest place the player has reported. */
    var furthestMs = 0L
        private set

    /** The earliest place the player has reported since a test last put this up. */
    var lowestMs = Long.MAX_VALUE

    init {
        val _ =
            scope.launch {
                player.positionMs.collect {
                    furthestMs = maxOf(furthestMs, it)
                    lowestMs = minOf(lowestMs, it)
                }
            }
    }
}

private suspend fun withPlayer(
    part: PlayingPart?,
    missingMs: Long = 0L,
    block: suspend PlayerWithParts.() -> Unit,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val rig = PlayerWithParts(part, missingMs, scope)
    try {
        rig.player.load(rig.files)
        rig.block()
    } finally {
        rig.player.releasePlayer()
        rig.files.forEach { URL.revokeObjectURL(it.url) }
        scope.cancel()
    }
}

private fun partTo(endMs: Long) =
    PlayingPart(
        entryId = ReadingOrderEntryId("part"),
        bookId = BookId("tales"),
        name = "The Snow Queen",
        startMs = PART_START_MS,
        endMs = endMs,
        bookDurationMs = BOOK_MS,
    )
