package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.core.spec.style.scopes.FunSpecContainerScope
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent

private const val BOOK_MS = 7_200_000L

private val bookA = BookId("book-a")
private val bookB = BookId("book-b")

/**
 * "Restart from the beginning" and "Mark as not started" on Book Detail while the player has the book, through the real
 * [PlayerSession], [PlaybackManagerImpl] and [ProgressTracker], saving to a real Room table. Only the audio is fake.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookStartOverTest :
    FunSpec({
        context("Restart from the beginning") {
            startsOver { restart(it) }
            leavesStories { restart(it) }
        }

        context("Mark as not started") {
            startsOver { markNotStarted(it) }
            leavesStories { markNotStarted(it) }
        }
    })

private suspend fun JumpRig.restart(bookId: BookId): AppResult<Unit> = startOver.restart(bookId)

private suspend fun JumpRig.markNotStarted(bookId: BookId): AppResult<Unit> = startOver.markNotStarted(bookId)

private val JumpRig.startOver: BookStartOver
    get() = PlayerStartOver(session = session.session, progressTracker = tracker, positions = positions)

private suspend fun JumpRig.succeeds(startOver: suspend () -> AppResult<Unit>) {
    val answer = session.scope.async { startOver() }
    testScope.runCurrent()
    answer.await().shouldBeInstanceOf<AppResult.Success<Unit>>()
    settle()
}

private fun JumpRig.finishes(bookId: BookId) {
    playing(bookId, BOOK_MS - 1_000)
    player.advancePosition(BOOK_MS)
    player.emitState(PlaybackState.Ended)
    testScope.runCurrent()
}

private suspend fun JumpRig.markOf(story: ReadingOrderEntryId) = db.readingOrderPartMarkDao().liveForEntry(story.value)

/** Plays [bookId] over a stream so slow that it is loaded at its start, but nothing has sounded. */
private suspend fun JumpRig.startsSlowly(
    bookId: BookId,
    savedAt: Long,
) {
    savePlace(bookId, savedAt)
    player.isSlow = true
    session.session.playBook(bookId, null)
    testScope.runCurrent()
}

/** The player has reported [positionMs] in [bookId], but its save only goes on once the answer is completed. */
private fun JumpRig.reportsLate(
    bookId: BookId,
    positionMs: Long,
): CompletableDeferred<Unit> {
    val goesOn = CompletableDeferred<Unit>()
    tracker.places.later(bookId) {
        goesOn.await()
        val _ = tracker.places.save(bookId, PlaybackUpdate.PeriodicUpdate(positionMs, speed = 1f))
    }
    return goesOn
}

private suspend fun FunSpecContainerScope.startsOver(startOver: suspend JumpRig.(BookId) -> AppResult<Unit>) {
    // Android's service saves the places there; on the web the manager does.
    for (serviceSaves in [false, true]) {
        val wiring = wiring(serviceSaves)

        suspend fun JumpRig.startsOver(bookId: BookId) = succeeds { startOver(bookId) }

        suspend fun spec(
            name: String,
            autoRewinds: Boolean = false,
            block: suspend JumpRig.() -> Unit,
        ) = test("$name, $wiring") {
            startOverSpec(serviceSaves, autoRewinds, block)
        }

        spec("a playing book plays on from the beginning") {
            playing(bookA, PLACE_IN_A)

            startsOver(bookA)
            session.loaded.phase shouldBe PlayerPhase.Playing
            session.session.positionMs.value shouldBe 0L

            heard(5_000)
            pause()
            place(bookA).positionMs shouldBe 5_000L
            queued(bookA).positionMs shouldBe 5_000L
        }

        spec("a paused book rests at the beginning, and Play starts there") {
            playing(bookA, PLACE_IN_A)
            pause()

            startsOver(bookA)
            session.loaded.phase shouldBe PlayerPhase.Paused
            session.session.positionMs.value shouldBe 0L

            session.session.playPause()
            testScope.runCurrent()
            session.loaded.phase shouldBe PlayerPhase.Playing
            session.session.positionMs.value shouldBe 0L
            place(bookA).positionMs shouldBe 0L
        }

        spec("a headset plays a paused book from the beginning") {
            playing(bookA, PLACE_IN_A)
            pause()

            startsOver(bookA)
            headsetPlays()
            heard(5_000)
            headsetPauses()

            session.session.positionMs.value shouldBe 5_000L
            place(bookA).positionMs shouldBe 5_000L
        }

        spec("a part of the book in the player gives way to the whole book, from its beginning") {
            bothStories()
            hears(firstStory, to = 30 * MIN)

            startsOver(tales)
            session.loaded.phase shouldBe PlayerPhase.Playing
            session.session.playingPart.value shouldBe null
            session.session.positionMs.value shouldBe 0L

            heard(5_000)
            pause()
            place(tales).positionMs shouldBe 5_000L
            place(tales).readingOrderEntryId shouldBe null
        }

        spec("a place that can't be saved is said, and the player goes on saving") {
            playing(bookA, PLACE_IN_A)
            refusesStartsOver = true

            val answer = session.scope.async { startOver(bookA) }
            testScope.runCurrent()
            answer.await().shouldBeInstanceOf<AppResult.Failure>()

            settle()
            heard(5_000)
            pause()
            place(bookA).positionMs shouldBe 5_000L
        }

        spec("closing a paused book afterwards leaves it at the beginning") {
            playing(bookA, PLACE_IN_A)
            pause()

            startsOver(bookA)
            idle(60_000)
            session.session.closeBook()
            testScope.runCurrent()

            place(bookA).positionMs shouldBe 0L
            queued(bookA).positionMs shouldBe 0L
        }

        spec("a place the player had reported but not saved yet does not come back") {
            playing(bookA, PLACE_IN_A)
            val report = reportsLate(bookA, PLACE_IN_A)

            startsOver(bookA)
            report.complete(Unit)
            testScope.runCurrent()

            place(bookA).positionMs shouldBe 0L
            queued(bookA).positionMs shouldBe 0L
        }

        spec("a finished book in the player is no longer finished, and rests at the beginning") {
            finishes(bookA)
            place(bookA).isFinished shouldBe true

            startsOver(bookA)

            place(bookA).isFinished shouldBe false
            place(bookA).positionMs shouldBe 0L
            session.loaded.phase shouldBe PlayerPhase.Restored
            session.session.positionMs.value shouldBe 0L
        }

        spec("a book on its way to playing starts at the beginning") {
            savePlace(bookA, PLACE_IN_A)
            server.hold()
            session.session.playBook(bookA, null)
            testScope.runCurrent()

            startsOver(bookA)
            server.release()
            testScope.runCurrent()

            session.loaded.phase shouldBe PlayerPhase.Playing
            session.session.positionMs.value shouldBe 0L
            place(bookA).positionMs shouldBe 0L
        }

        spec("a start that was rewound a little and has not sounded yet is forgotten", autoRewinds = true) {
            startsSlowly(bookA, savedAt = 4_000L)
            session.session.positionMs.value shouldBe 0L

            startsOver(bookA)
            player.emitState(PlaybackState.Playing)
            testScope.runCurrent()

            session.loaded.phase shouldBe PlayerPhase.Playing
            place(bookA).positionMs shouldBe 0L
        }

        spec("another book in the player plays on where it is") {
            savePlace(bookB, PLACE_IN_B)
            playing(bookA, PLACE_IN_A)

            startsOver(bookB)

            place(bookB).positionMs shouldBe 0L
            session.loaded.bookId shouldBe bookA
            session.loaded.phase shouldBe PlayerPhase.Playing
            session.session.positionMs.value shouldBe PLACE_IN_A
        }
    }
}

private fun wiring(serviceSaves: Boolean) = if (serviceSaves) "with a playback service" else "without a playback service"

private fun startOverSpec(
    serviceSaves: Boolean,
    autoRewinds: Boolean = false,
    block: suspend JumpRig.() -> Unit,
) = jumpSpec(serviceSaves = serviceSaves, autoRewinds = autoRewinds) {
    if (serviceSaves) startService()
    block()
}

/** What is said of the stories of a book that starts over from its page. */
private suspend fun FunSpecContainerScope.leavesStories(startOver: suspend JumpRig.(BookId) -> AppResult<Unit>) {
    for (serviceSaves in [false, true]) {
        val wiring = wiring(serviceSaves)

        for ([story, heardTo] in [firstStory to 30 * MIN, lastStory to STORY_ENDS + 5 * MIN]) {
            test("the ${story.value} story that played is not finished by it, nor by skipping past it, $wiring") {
                startOverSpec(serviceSaves) {
                    bothStories()
                    hears(story, to = heardTo)

                    succeeds { startOver(tales) }
                    markOf(firstStory) shouldBe null
                    markOf(lastStory) shouldBe null

                    session.session.seekTo(STORY_ENDS + 10 * MIN)
                    testScope.runCurrent()
                    pause()
                    markOf(firstStory) shouldBe null
                    markOf(lastStory) shouldBe null
                }
            }
        }

        for ([story, endMs] in [firstStory to STORY_ENDS, lastStory to TALES_MS]) {
            test("the ${story.value} story that rests at its end keeps what is said of it, $wiring") {
                startOverSpec(serviceSaves) {
                    bothStories()
                    hears(story, to = endMs - 5 * MIN)
                    session.session.seekTo(endMs)
                    testScope.runCurrent()
                    val finish = markOf(story).shouldNotBeNull()
                    finish.finishedAt.shouldNotBeNull()
                    // The reader takes it back by hand, and the player still rests at the end.
                    val taken = finish.copy(finishedAt = null)
                    db.readingOrderPartMarkDao().upsert(taken)

                    succeeds { startOver(tales) }
                    testScope.runCurrent()

                    markOf(story) shouldBe taken
                    place(tales).positionMs shouldBe 0L
                    place(tales).readingOrderEntryId shouldBe null
                    session.session.playingPart.value shouldBe null
                    session.session.positionMs.value shouldBe 0L
                }
            }
        }
    }
}
