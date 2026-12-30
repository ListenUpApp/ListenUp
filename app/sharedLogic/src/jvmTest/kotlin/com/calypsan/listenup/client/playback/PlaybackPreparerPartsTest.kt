package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/** What a start plays, a part or the book, and where it begins. */
class PlaybackPreparerPartsTest :
    FunSpec({
        context("a part the listener picks starts") {
            test("at the place of its book, when that is inside it, wherever it was reached") {
                partSpec {
                    savePlace(tales, 70 * MIN)
                    picks(lastStory) shouldBe 70 * MIN
                }
            }

            test("else at the last place heard inside it") {
                partSpec {
                    savePlace(tales, 10 * MIN)
                    heardBefore(60 * MIN, 80 * MIN)
                    picks(lastStory) shouldBe 80 * MIN
                }
            }

            test("else at its beginning") {
                partSpec {
                    savePlace(tales, 10 * MIN)
                    picks(lastStory) shouldBe STORY_ENDS
                }
            }

            test("at its beginning when it is finished, even with a place inside it from before") {
                partSpec {
                    heardBefore(60 * MIN, 120 * MIN, at = 2_000L)
                    savePlace(tales, 70 * MIN, entryId = lastStory, lastPlayedAt = 1_000L)
                    picks(lastStory) shouldBe STORY_ENDS
                }
            }

            test("where it was left when it was finished and then started again, but not in its ending") {
                partSpec {
                    heardBefore(60 * MIN, 120 * MIN, at = 1_000L)
                    savePlace(tales, 70 * MIN, entryId = lastStory, lastPlayedAt = 2_000L)
                    picks(lastStory) shouldBe 70 * MIN
                }
                partSpec {
                    heardBefore(60 * MIN, 120 * MIN, at = 1_000L)
                    savePlace(tales, 119 * MIN, entryId = lastStory, lastPlayedAt = 2_000L)
                    picks(lastStory) shouldBe STORY_ENDS
                }
            }

            test("where another device got to in it since") {
                partSpec {
                    savePlace(tales, 70 * MIN, entryId = lastStory)
                    server.places[tales] = serverPlace(90 * MIN, lastPlayedAt = 5_000L, entryId = lastStory)
                    picks(lastStory) shouldBe 90 * MIN
                }
            }
        }

        test("the rewind after a break never goes before the beginning of the part, nor is it saved") {
            partSpec(autoRewinds = true) {
                savePlace(tales, STORY_ENDS + 3_000L, entryId = lastStory, lastPlayedAt = 1_000L)
                picks(lastStory) shouldBe STORY_ENDS

                starts(at = STORY_ENDS)
                place(tales).positionMs shouldBe STORY_ENDS + 3_000L
            }
        }

        context("the part that is loaded") {
            test("goes on from its place, also when enough of it was heard to call it finished") {
                partSpec {
                    val _ = picks(lastStory)
                    heardBefore(60 * MIN, 119 * MIN)
                    savePlace(tales, 119 * MIN - 1_000L, entryId = lastStory)
                    resumes() shouldBe 119 * MIN - 1_000L
                }
            }

            test("starts over once its end was reached") {
                partSpec {
                    val _ = picks(firstStory)
                    savePlace(tales, STORY_ENDS - 1, entryId = firstStory)
                    resumes() shouldBe STORY_STARTS
                }
            }

            test("is not left by moves made before Play, and starts over when they reach its end") {
                partSpec {
                    val _ = picks(firstStory)
                    savePlace(tales, 59 * MIN, entryId = firstStory)
                    resumes(PlaybackStart.Moved([PlaybackMove.Skip(5 * MIN)])) shouldBe STORY_STARTS
                    resumes(PlaybackStart.Moved([PlaybackMove.Skip(-5 * MIN)])) shouldBe 54 * MIN
                    resumes(PlaybackStart.At(80 * MIN)) shouldBe STORY_STARTS
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                }
            }

            test("takes the new chapters and name it was given meanwhile") {
                partSpec {
                    val _ = picks(firstStory)
                    story(firstStory, startMs = STORY_STARTS, endMs = 50 * MIN, name = "The Snow Queen, retold")
                    val _ = resumes()
                    tracker.parts
                        .of(tales)
                        .shouldNotBeNull()
                        .name shouldBe "The Snow Queen, retold"
                    tracker.parts
                        .of(tales)
                        .shouldNotBeNull()
                        .endMs shouldBe 50 * MIN
                }
            }

            test("plays to its old end when it was taken out of its order meanwhile") {
                partSpec {
                    val _ = picks(firstStory)
                    story(firstStory, startMs = STORY_STARTS, endMs = STORY_ENDS, name = "The Snow Queen", deletedAt = 5)
                    val _ = resumes()
                    tracker.parts.of(tales)?.endMs shouldBe STORY_ENDS
                }
            }

            test("gives way to what another device played later: another part, or the book itself") {
                partSpec {
                    val _ = picks(firstStory)
                    starts(at = STORY_STARTS)
                    server.places[tales] = serverPlace(90 * MIN, lastPlayedAt = NEWEST, entryId = lastStory)
                    resumes() shouldBe 90 * MIN
                    tracker.parts.of(tales)?.entryId shouldBe lastStory

                    starts(at = 90 * MIN)
                    server.places[tales] = serverPlace(30 * MIN, lastPlayedAt = NEWEST + 1)
                    resumes() shouldBe 30 * MIN
                    tracker.parts.of(tales).shouldBeNull()
                }
            }

            test("stays when the book was only marked as finished elsewhere") {
                partSpec {
                    val _ = picks(firstStory)
                    starts(at = STORY_STARTS)
                    server.places[tales] = serverPlace(TALES_MS, lastPlayedAt = NEWEST, finishedAt = 5L)
                    resumes() shouldBe STORY_STARTS
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                }
            }
        }

        context("with nothing loaded") {
            test("a place in a part plays that part") {
                partSpec {
                    savePlace(tales, 70 * MIN, entryId = lastStory)
                    resumes() shouldBe 70 * MIN
                    tracker.parts.of(tales)?.name shouldBe "The Little Match Girl"
                }
            }

            test("a place in a part that is in no order any more is a place in the book") {
                partSpec {
                    story(lastStory, startMs = STORY_ENDS, endMs = TALES_MS, name = "Gone", deletedAt = 5)
                    savePlace(tales, 70 * MIN, entryId = lastStory)
                    resumes() shouldBe 70 * MIN
                    tracker.parts.of(tales).shouldBeNull()
                }
            }

            test("the part of another book is let go of") {
                partSpec {
                    val _ = picks(lastStory)
                    val _ = resumes(bookId = bookC)
                    tracker.parts.loaded.value
                        .shouldBeNull()
                }
            }
        }

        test("a book the listener opened stays the book, though its place is in a part") {
            partSpec {
                savePlace(tales, 70 * MIN, entryId = lastStory, lastPlayedAt = NEWEST)
                tracker.parts.chooseBook(tales, atMs = 1L)
                resumes() shouldBe 70 * MIN
                tracker.parts.of(tales).shouldBeNull()
            }
        }

        test("a part of a finished book starts without starting the book over") {
            partSpec {
                positions.savePlaybackState(tales, PlaybackUpdate.BookFinished(TALES_MS)).shouldBeInstanceOf<AppResult.Success<Unit>>()
                picks(firstStory) shouldBe STORY_STARTS
                starts(at = STORY_STARTS)
                place(tales).isFinished shouldBe true
                resumes() shouldBe STORY_STARTS
                place(tales).isFinished shouldBe true
            }
        }
    })

private val bookC = BookId("book-c")

private suspend fun JumpRig.picks(id: ReadingOrderEntryId): Long {
    tracker.parts.choose(onRecord(id))
    return resumes(PlaybackStart.Part)
}

private suspend fun JumpRig.resumes(
    start: PlaybackStart = PlaybackStart.Resume,
    bookId: BookId = tales,
): Long =
    manager
        .prepareForPlayback(bookId, start)
        .shouldBeInstanceOf<AppResult.Success<PlaybackManager.PrepareResult>>()
        .data
        .also { tracker.parts.handOver(it.audioId.shouldNotBeNull()) }
        .resumePositionMs

private suspend fun JumpRig.starts(at: Long) = tracker.onPlaybackStartedNow(tales, at, speed = 1f, durationMs = TALES_MS)
