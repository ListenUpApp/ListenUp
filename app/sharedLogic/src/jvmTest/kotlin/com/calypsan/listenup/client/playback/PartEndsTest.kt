package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.data.repository.LoadedBookRepositoryImpl
import com.calypsan.listenup.client.test.fake.FakeHomeRepository
import com.calypsan.listenup.client.test.fake.FakeLoadedBookStore
import com.calypsan.listenup.client.test.fake.FakePlayer
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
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

                        session.session.playWholeBook(tales)
                        testScope.runCurrent()
                        heard(MIN)
                        pause()
                        place(tales).isFinished shouldBe false
                        queued(tales).finished shouldBe false
                    }
                }

                test("the next launch doesn't bring back a part that has ended, and does one they were in") {
                    partSpec(serviceSaves = serviceSaves, keepsHistory = true) {
                        if (serviceSaves) startService()
                        hears(firstStory, to = 30 * MIN)
                        pause()
                        loadedAtNextLaunch() shouldBe tales
                        hears(firstStory, to = 59 * MIN)
                        heard(2 * MIN)
                        loadedAtNextLaunch().shouldBeNull()
                        hears(lastStory, to = 119 * MIN)
                        pause()
                        loadedAtNextLaunch() shouldBe tales
                        session.session.playPause()
                        testScope.runCurrent()
                        heard(2 * MIN)
                        restsUnfinishedAt(STORY_ENDS)
                        loadedAtNextLaunch().shouldBeNull()
                    }
                }

                test("nor does a player that says the audio is over a moment early") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        hears(lastStory, to = TALES_MS - 500)
                        player.emitState(PlaybackState.Ended)
                        testScope.runCurrent()
                        restsUnfinishedAt(STORY_ENDS)
                    }
                }

                test("nor does a breakdown in the end credits, after which the listener picks a chapter and closes the book") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        chaptersOfTales()
                        hears(lastStory, to = TALES_MS - 30_000)
                        player.emitState(PlaybackState.Error(PlaybackError.ConnectionLost()))
                        testScope.testScheduler.advanceTimeBy(2 * MIN)
                        testScope.runCurrent()
                        session.session.seekToChapter(0)
                        testScope.runCurrent()
                        session.session.closeBook()
                        testScope.runCurrent()
                        place(tales).isFinished shouldBe false
                    }
                }

                test("at three times the speed it stops once, at its end, however far the player ran on") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        hears(firstStory, to = STORY_ENDS - 400)
                        session.session.setSpeed(3f)
                        testScope.runCurrent()
                        val pauses = player.calls.count { it == FakePlayer.Call.Pause }
                        heard(750)
                        heard(0)
                        session.loaded.phase shouldBe PlayerPhase.Finished
                        player.calls.count { it == FakePlayer.Call.Pause } shouldBe pauses + 1
                        player.positionMs.value shouldBe STORY_ENDS - 1
                        place(tales).positionMs shouldBe STORY_ENDS - 1
                        place(tales).readingOrderEntryId shouldBe firstStory.value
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
                        finishTales()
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

        test("a stream that breaks in the last second ends the part: Play starts it over, clear of the broken audio") {
            partSpec(serviceSaves = true) {
                startService()
                hears(lastStory, to = TALES_MS - 500)
                streamBreaksAtTheEndOf(onRecord(lastStory))
                restsUnfinishedAt(STORY_ENDS)

                session.session.playPause()
                testScope.runCurrent()
                player.positionMs.value shouldBe STORY_ENDS
                session.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        context("the listening history") {
            test("ends a part where it was heard to, not where the player was put back to") {
                partSpec(keepsHistory = true) {
                    hears(firstStory, to = 59 * MIN)
                    heard(MIN + 40)
                    session.loaded.phase shouldBe PlayerPhase.Finished
                    history() shouldBe [STORY_STARTS to STORY_ENDS + 40]
                }
            }

            test("counts nothing that a skip to the end left out") {
                partSpec(keepsHistory = true) {
                    hears(firstStory, to = 9 * MIN)
                    heard(MIN)
                    session.session.seekTo(STORY_ENDS)
                    testScope.runCurrent()
                    session.loaded.phase shouldBe PlayerPhase.Finished
                    history() shouldBe [STORY_STARTS to 10 * MIN]
                }
            }

            test("of the last part ends with the book, and still finishes nothing") {
                partSpec(keepsHistory = true) {
                    hears(lastStory, to = 119 * MIN)
                    heard(MIN - 500)
                    player.emitState(PlaybackState.Ended)
                    testScope.runCurrent()
                    history() shouldBe [STORY_ENDS to TALES_MS]
                    place(tales).isFinished shouldBe false
                }
            }
        }

        test("a headset that plays while another part loads still plays the one before") {
            partSpec(serviceSaves = true) {
                startService()
                hears(lastStory, to = 90 * MIN)
                server.hold()
                session.session.partPlay.play(onRecord(firstStory))
                testScope.runCurrent()

                // A headset reaches the player itself, which the service hears.
                tracker.onPlaybackStarted(tales, 90 * MIN, speed = 1f, durationMs = TALES_MS)
                testScope.runCurrent()
                tracker.parts.heldAs(tales)?.entryId shouldBe lastStory
                place(tales).readingOrderEntryId shouldBe lastStory.value
                place(tales).positionMs shouldBe 90 * MIN

                server.release()
                testScope.runCurrent()
                player.positionMs.value shouldBe STORY_STARTS
                heard(5_000)
                tracker.parts.heldAs(tales)?.entryId shouldBe firstStory
                place(tales).readingOrderEntryId shouldBe firstStory.value
            }
        }

        [false, true].forEach { isCalledOff ->
            val ending = if (isCalledOff) "is called off" else "fails"
            test("a headset that plays after the load of another part $ending plays the one before, to its end") {
                partSpec(serviceSaves = true) {
                    startService()
                    hears(firstStory, to = 50 * MIN)
                    pause()
                    loadEndsEarly(isCalledOff) { session.session.partPlay.play(onRecord(lastStory)) }

                    headsetPlays()
                    heard(5 * MIN)
                    headsetPauses()
                    place(tales).positionMs shouldBe 55 * MIN
                    place(tales).readingOrderEntryId shouldBe firstStory.value

                    headsetPlays()
                    heard(5 * MIN)
                    place(tales).positionMs shouldBe STORY_ENDS - 1
                    place(tales).readingOrderEntryId shouldBe firstStory.value

                    session.session.partPlay.play(onRecord(lastStory))
                    testScope.runCurrent()
                    player.positionMs.value shouldBe STORY_ENDS
                    tracker.parts.heldAs(tales)?.entryId shouldBe lastStory
                    place(tales).readingOrderEntryId shouldBe lastStory.value
                }
            }
        }

        test("a paused part that was made longer, picked again, plays to its new end") {
            partSpec(serviceSaves = true) {
                startService()
                hears(firstStory, to = 50 * MIN)
                pause()
                story(firstStory, startMs = STORY_STARTS, endMs = 70 * MIN, name = "The Snow Queen")
                session.session.partPlay.play(onRecord(firstStory))
                testScope.runCurrent()
                tracker.parts.heldAs(tales)?.endMs shouldBe 70 * MIN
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

        context("where another device's clock runs ahead,") {
            test("a part picked again once the player was closed is what plays") {
                partSpec {
                    hears(firstStory, to = 10 * MIN)
                    session.session.closeBook()
                    testScope.runCurrent()
                    savePlace(tales, 90 * MIN, entryId = lastStory, lastPlayedAt = NEWEST)
                    session.session.partPlay.play(onRecord(firstStory))
                    testScope.runCurrent()
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                }
            }

            test("so is the book, picked again while it is paused") {
                partSpec {
                    playing(tales, 10 * MIN)
                    pause()
                    savePlace(tales, 90 * MIN, entryId = lastStory, lastPlayedAt = NEWEST)
                    testScope.runCurrent()
                    session.session.playWholeBook(tales)
                    testScope.runCurrent()
                    tracker.parts.of(tales).shouldBeNull()
                    player.positionMs.value shouldBe 90 * MIN
                }
            }

            test("but once it has played on, Play goes by the other device") {
                partSpec {
                    playing(tales, 10 * MIN)
                    pause()
                    session.session.playWholeBook(tales)
                    heard(MIN)
                    pause()
                    savePlace(tales, 90 * MIN, entryId = lastStory, lastPlayedAt = NEWEST)
                    testScope.runCurrent()
                    session.session.playPause()
                    testScope.runCurrent()
                    tracker.parts.of(tales)?.entryId shouldBe lastStory
                }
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

        test("Play starts the whole book over once that is marked as finished, with the part paused midway") {
            partSpec {
                hears(firstStory, to = 30 * MIN)
                pause()
                positions.markComplete(tales)
                testScope.runCurrent()
                session.session.playBook(tales, null)
                testScope.runCurrent()
                tracker.parts.of(tales).shouldBeNull()
                player.positionMs.value shouldBe 0L
            }
        }

        test("Play goes on with a part picked after the book was finished") {
            partSpec {
                finishTales()
                hears(firstStory, to = 30 * MIN)
                pause()
                session.session.playBook(tales, null)
                testScope.runCurrent()
                tracker.parts.of(tales)?.entryId shouldBe firstStory
                player.positionMs.value shouldBe 30 * MIN
            }
        }

        test("Play on a book left partway through a part goes on with the part, after another book too") {
            partSpec {
                hears(firstStory, to = 30 * MIN)
                pause()
                playing(BookId("book-a"), 5 * MIN)
                session.session.playBook(tales, null)
                testScope.runCurrent()
                tracker.parts.of(tales)?.entryId shouldBe firstStory
                player.positionMs.value shouldBe 30 * MIN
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

/** What was heard of [tales], from where to where. */
private suspend fun JumpRig.history(): List<Pair<Long, Long>> =
    db
        .listeningEventDao()
        .getByBookForUser("u1", tales.value)
        .sortedBy { it.startedAt }
        .map { it.startPositionMs to it.endPositionMs }

/** The part has ended, and [positionMs] is kept and sent as the place of a book that is not finished. */
private suspend fun JumpRig.restsUnfinishedAt(positionMs: Long) {
    session.loaded.phase shouldBe PlayerPhase.Finished
    manager.playing.value shouldBe false
    place(tales).positionMs shouldBe positionMs
    place(tales).isFinished shouldBe false
    queued(tales).positionMs shouldBe positionMs
    queued(tales).finished shouldBe false
}

/** The book the player holds once the app has been closed and opened again, with nothing else in progress. */
private suspend fun JumpRig.loadedAtNextLaunch(): BookId? =
    LoadedBookRepositoryImpl(
        store = FakeLoadedBookStore(session.store.stored),
        bookRepository = session.books,
        positionRepository = positions,
        homeRepository = FakeHomeRepository(),
        engine = FakePlayerEngine(),
        parts = PlayingParts(),
        partsOnRecord = realPartsOnRecord(db),
    ).loadedBookId()
