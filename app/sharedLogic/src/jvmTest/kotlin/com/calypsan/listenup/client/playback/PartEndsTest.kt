package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.fake.FakePlayer
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent

/** What hearing a part leaves behind in the database and in what is sent to the server, over a real player stack. */
@OptIn(ExperimentalCoroutinesApi::class)
class PartEndsTest :
    FunSpec({
        [false, true].forEach { serviceSaves ->
            context(if (serviceSaves) "where a service saves, as on Android," else "where the manager saves,") {
                test("the last part of a book ends without finishing it, and rests at its beginning") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        hears(lastStory, to = 119 * MIN)
                        heard(2 * MIN)
                        restsUnfinishedAt(STORY_ENDS)

                        session.session.playBook(tales, null)
                        testScope.runCurrent()
                        heard(MIN)
                        pause()
                        place(tales).isFinished shouldBe false
                        queued(tales).finished shouldBe false
                    }
                }

                test("nor does a player that says the audio is over, or that breaks down there") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        [PlaybackState.Ended, PlaybackState.Error(PlaybackError.ConnectionLost())]
                            .forEach { last ->
                                hears(lastStory, to = TALES_MS - 500)
                                player.emitState(last)
                                testScope.runCurrent()
                                place(tales).isFinished shouldBe false
                            }
                    }
                }

                test("nor does closing the player in the end credits, or a seek there while paused") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        hears(lastStory, to = 100 * MIN)
                        pause()
                        session.session.seekTo(TALES_MS - 5_000)
                        testScope.runCurrent()
                        place(tales).isFinished shouldBe false
                        session.session.closeBook()
                        testScope.runCurrent()
                        place(tales).isFinished shouldBe false
                    }
                }

                test("a part of a finished book leaves it finished") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        positions
                            .savePlaybackState(tales, PlaybackUpdate.BookFinished(TALES_MS))
                            .shouldBeInstanceOf<AppResult.Success<Unit>>()
                        val finishedAt = place(tales).finishedAt
                        hears(firstStory, to = 59 * MIN)
                        heard(2 * MIN)
                        session.loaded.phase shouldBe PlayerPhase.Finished
                        session.session.playPause()
                        testScope.runCurrent()
                        player.positionMs.value shouldBe STORY_STARTS
                        place(tales).isFinished shouldBe true
                        place(tales).finishedAt shouldBe finishedAt
                        queued(tales).finished shouldBe true
                    }
                }
            }
        }

        test("paused in the end credits, it goes on from there, with no jump back to the place that was saved") {
            partSpec {
                hears(lastStory, to = TALES_MS - 20_000)
                pause()
                place(tales).positionMs shouldNotBe TALES_MS - 20_000
                val before = player.calls.size
                session.session.playPause()
                testScope.runCurrent()
                player.calls.drop(before) shouldBe [FakePlayer.Call.Play]
                player.positionMs.value shouldBe TALES_MS - 20_000
            }
        }

        test("a rewind after a long pause stays inside the part") {
            partSpec(autoRewinds = true) {
                hears(lastStory, to = STORY_ENDS + 3_000)
                pause()
                idle(120 * MIN)
                session.session.playPause()
                testScope.runCurrent()
                player.positionMs.value shouldBe STORY_ENDS
            }
        }

        test("a place another device reached in another part decides what Play plays") {
            partSpec {
                hears(firstStory, to = 10 * MIN)
                pause()
                savePlace(tales, 90 * MIN, entryId = lastStory, lastPlayedAt = NEWEST)
                testScope.runCurrent()
                session.session.playPause()
                testScope.runCurrent()
                tracker.parts.of(tales)?.entryId shouldBe lastStory
                player.positionMs.value shouldBe 90 * MIN
            }
        }

        context("Undo after picking a part") {
            test("goes back to where the book was, as the book") {
                partSpec {
                    playing(tales, 90 * MIN)
                    val undo = jump.playPart(onRecord(firstStory))
                    val plays = playsFrom(undo)
                    testScope.runCurrent()
                    player.positionMs.value shouldBe STORY_STARTS
                    heard(5_000)
                    plays.await() shouldBe true
                    undo.undo()
                    testScope.runCurrent()
                    player.positionMs.value shouldBe 90 * MIN
                    tracker.parts.of(tales).shouldBeNull()
                    session.loaded.phase shouldBe PlayerPhase.Playing
                    place(tales).readingOrderEntryId.shouldBeNull()
                }
            }

            test("goes back into the part that played before") {
                partSpec {
                    hears(lastStory, to = 90 * MIN)
                    val undo = jump.playPart(onRecord(firstStory))
                    testScope.runCurrent()
                    heard(5_000)
                    undo.undo()
                    testScope.runCurrent()
                    player.positionMs.value shouldBe 90 * MIN
                    tracker.parts.of(tales)?.entryId shouldBe lastStory
                    pause()
                    place(tales).readingOrderEntryId shouldBe lastStory.value
                }
            }
        }

        test("the place a part would lose is told, but not when it goes on there") {
            partSpec {
                savePlace(tales, 90 * MIN)
                jump.placeLostBy(onRecord(firstStory)) shouldBe 90 * MIN
                jump.placeLostBy(onRecord(lastStory)).shouldBeNull()
            }
        }
    })

private suspend fun JumpRig.hears(
    id: ReadingOrderEntryId,
    to: Long,
) {
    session.session.partPlay.play(onRecord(id))
    testScope.runCurrent()
    player.advancePosition(to)
    testScope.runCurrent()
}

/** The part has ended, and [positionMs] is kept and sent as the place of a book that is not finished. */
private suspend fun JumpRig.restsUnfinishedAt(positionMs: Long) {
    session.loaded.phase shouldBe PlayerPhase.Finished
    manager.playing.value shouldBe false
    place(tales).positionMs shouldBe positionMs
    place(tales).isFinished shouldBe false
    queued(tales).positionMs shouldBe positionMs
    queued(tales).finished shouldBe false
}
