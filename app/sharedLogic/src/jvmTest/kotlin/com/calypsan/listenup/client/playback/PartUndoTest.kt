package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent

/** Undo of playing a part puts back the place the book had, whoever reached it and whatever the book was played as. */
@OptIn(ExperimentalCoroutinesApi::class)
class PartUndoTest :
    FunSpec({
        for (origin in Origin.entries) {
            for (isLoaded in [true, false]) {
                for (hasService in [true, false]) {
                    val state = if (isLoaded) "with the part paused here" else "with nothing loaded"
                    val wiring = if (hasService) "with the playback service" else "without the playback service"
                    test("back to ${origin.words}, $state, $wiring") {
                        partSpec(serviceSaves = hasService) {
                            if (hasService) startService()
                            if (isLoaded) {
                                hears(firstStory, to = 30 * MIN)
                                pause()
                            }
                            savePlace(
                                bookId = tales,
                                positionMs = origin.positionMs,
                                finishedAt = origin.finishedAt,
                                lastPlayedAt = NEWEST,
                                entryId = origin.entryId,
                            )
                            idle(NEWEST)
                            testScope.runCurrent()
                            val before = place(tales).asLeft

                            val undo = jump.playPart(onRecord(firstStory))
                            settle()
                            val _ = undo.placeLeft()
                            heard(5_000)
                            tracker.parts.of(tales)?.entryId shouldBe firstStory
                            undo.undo()
                            settle()

                            place(tales).asLeft shouldBe before
                            manager.playing.value shouldBe false
                            tracker.parts.of(tales)?.entryId shouldBe origin.entryId

                            session.session.playPause()
                            settle()
                            tracker.parts.of(tales)?.entryId shouldBe origin.entryId
                            player.positionMs.value shouldBe origin.playsFromMs
                        }
                    }
                }
            }
        }

        test("a story is heard to play when word that it does comes before word of where it is") {
            partSpec {
                savePlace(tales, 5 * MIN)
                val undo = jump.playPart(onRecord(lastStory))
                settle()
                player.advancePosition(0L)
                testScope.runCurrent()
                val answer = playsFrom(undo)
                testScope.runCurrent()
                player.advancePosition(STORY_ENDS)
                testScope.runCurrent()
                answer.isCompleted shouldBe false

                heard(500)
                answer.await() shouldBe true
            }
        }

        test("a book that couldn't be loaded plays from the place picked since, outside the part it was left in") {
            partSpec {
                talesFailToLoad()
                session.session.seekTo(90 * MIN)
                session.session.playPause()
                testScope.runCurrent()
                player.positionMs.value shouldBe 90 * MIN
                tracker.parts.of(tales).shouldBeNull()
            }
        }

        test("and with the part, from a place picked inside it") {
            partSpec {
                talesFailToLoad()
                session.session.seekTo(40 * MIN)
                session.session.playPause()
                testScope.runCurrent()
                player.positionMs.value shouldBe 40 * MIN
                tracker.parts.of(tales)?.entryId shouldBe firstStory
            }
        }
    })

/** Where a tablet left the book. */
private enum class Origin(
    val words: String,
    val positionMs: Long,
    val entryId: ReadingOrderEntryId? = null,
    val finishedAt: Long? = null,
    val playsFromMs: Long = positionMs,
) {
    Outside("a place in the book outside the part", 90 * MIN),
    Inside("a place in the book that the part has too", 40 * MIN),
    SamePart("a place in the same part", 40 * MIN, firstStory),
    OtherPart("a place in another part", 90 * MIN, lastStory),
    Finished("a finished book", TALES_MS, finishedAt = 5_000L, playsFromMs = 0L),
}

private val PlaybackPositionEntity.asLeft
    get() = [positionMs, readingOrderEntryId, isFinished, finishedAt, startedAt]

/** The book was left in its first story, another one played, and then it can't be loaded again. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun JumpRig.talesFailToLoad() {
    hears(firstStory, to = 30 * MIN)
    pause()
    playing(BookId("book-a"), 5 * MIN)
    loadEndsEarly(isCalledOff = false) { session.session.playBook(tales, null) }
}
