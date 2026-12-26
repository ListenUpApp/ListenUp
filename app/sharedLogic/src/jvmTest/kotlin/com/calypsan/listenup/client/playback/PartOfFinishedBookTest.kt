package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakePlayer
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * A part of a book that was finished before: the finish stands while only the part plays, says nothing of where the
 * listener is in it, and ends once they go on with the book itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PartOfFinishedBookTest :
    FunSpec({
        [false, true].forEach { isFinished ->
            context(if (isFinished) "of a finished book, a paused part" else "of a book under way, a paused part") {
                test("goes on from a later place another device reached in it") {
                    partSpec {
                        if (isFinished) finishTales()
                        hears(firstStory, to = 10 * MIN)
                        pause()
                        savePlace(
                            tales,
                            40 * MIN,
                            finishedAt = 5L.takeIf { isFinished },
                            lastPlayedAt = NEWEST,
                            entryId = firstStory,
                        )
                        testScope.runCurrent()

                        session.session.playPause()
                        testScope.runCurrent()
                        player.positionMs.value shouldBe 40 * MIN
                        tracker.parts.of(tales)?.entryId shouldBe firstStory
                        place(tales).isFinished shouldBe isFinished
                    }
                }

                test("gives way to a later place in another part") {
                    partSpec {
                        if (isFinished) finishTales()
                        hears(firstStory, to = 10 * MIN)
                        pause()
                        savePlace(
                            tales,
                            90 * MIN,
                            finishedAt = 5L.takeIf { isFinished },
                            lastPlayedAt = NEWEST,
                            entryId = lastStory,
                        )
                        testScope.runCurrent()

                        session.session.playPause()
                        testScope.runCurrent()
                        tracker.parts.of(tales)?.entryId shouldBe lastStory
                        player.positionMs.value shouldBe 90 * MIN
                        place(tales).isFinished shouldBe isFinished
                    }
                }
            }
        }

        test("a finish of the book on another device leaves a paused part where it is") {
            partSpec {
                hears(firstStory, to = 10 * MIN)
                pause()
                savePlace(tales, TALES_MS, finishedAt = 5L, lastPlayedAt = NEWEST)
                testScope.runCurrent()

                val before = player.calls.size
                session.session.playPause()
                testScope.runCurrent()
                player.calls.drop(before) shouldBe [FakePlayer.Call.Play]
                player.positionMs.value shouldBe 10 * MIN
                tracker.parts.of(tales)?.entryId shouldBe firstStory
            }
        }

        [false, true].forEach { serviceSaves ->
            context("left for the book while it plays, ${if (serviceSaves) "where a service saves" else "where the manager saves"},") {
                test("by opening the book, it is a new listen that keeps its place") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        finishTales()
                        hears(firstStory, to = 10 * MIN)
                        session.session.playBook(tales, null)
                        settle()
                        isListenedToAgain()
                        heard(30 * MIN)
                        pause()
                        isListenedToAgain()
                        place(tales).positionMs shouldBe 40 * MIN
                    }
                }

                test("by a chapter outside it, it is a new listen that keeps its place") {
                    partSpec(serviceSaves = serviceSaves) {
                        if (serviceSaves) startService()
                        chaptersOfTales()
                        finishTales()
                        hears(firstStory, to = 10 * MIN)
                        session.session.seekToChapter(2)
                        settle()
                        isListenedToAgain()
                        heard(30 * MIN)
                        pause()
                        isListenedToAgain()
                        place(tales).positionMs shouldBe 90 * MIN
                    }
                }
            }
        }

        test("left for the book, that place is still there after a restart") {
            runTest {
                val db = createInMemoryTestDatabase(StandardTestDispatcher(testScheduler))
                try {
                    seedBooks(db)
                    withRig(db) {
                        bothStories()
                        finishTales()
                        hears(firstStory, to = 10 * MIN)
                        session.session.playBook(tales, null)
                        settle()
                        heard(30 * MIN)
                        pause()
                    }
                    withRig(db) {
                        session.session.playBook(tales, null)
                        testScope.runCurrent()
                        player.positionMs.value shouldBe 40 * MIN
                        place(tales).positionMs shouldBe 40 * MIN
                    }
                } finally {
                    db.close()
                }
            }
        }

        [false, true].forEach { isCalledOff ->
            val ending = if (isCalledOff) "is called off" else "fails"
            test("left for the book, whose load $ending: a headset's Play is a new listen that outlives a restart") {
                runTest {
                    val db = createInMemoryTestDatabase(StandardTestDispatcher(testScheduler))
                    try {
                        seedBooks(db)
                        withRig(db, serviceSaves = true) {
                            startService()
                            bothStories()
                            finishTales()
                            hears(firstStory, to = 50 * MIN)
                            pause()
                            loadEndsEarly(isCalledOff) { session.session.playBook(tales, null) }

                            headsetPlays(from = 50 * MIN, to = 80 * MIN)
                            isListenedToAgain()
                        }
                        withRig(db) {
                            session.session.playBook(tales, null)
                            testScope.runCurrent()
                            player.positionMs.value shouldBe 80 * MIN
                        }
                    } finally {
                        db.close()
                    }
                }
            }
        }

        test("left for the book while it is paused, the finish stands until the book plays") {
            partSpec {
                chaptersOfTales()
                finishTales()
                hears(firstStory, to = 10 * MIN)
                pause()
                session.session.seekToChapter(2)
                testScope.runCurrent()
                place(tales).isFinished shouldBe true

                session.session.playPause()
                testScope.runCurrent()
                isListenedToAgain()
                player.positionMs.value shouldBe STORY_ENDS
            }
        }
    })

/** The book plays as itself and is not finished any more, here or on the server. */
private suspend fun JumpRig.isListenedToAgain() {
    tracker.parts.of(tales).shouldBeNull()
    place(tales).isFinished shouldBe false
    place(tales).readingOrderEntryId.shouldBeNull()
    queued(tales).finished shouldBe false
}
