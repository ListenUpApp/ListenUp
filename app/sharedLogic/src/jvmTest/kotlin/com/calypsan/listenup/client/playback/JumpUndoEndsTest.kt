package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val bookA = BookId("book-a")
private val bookB = BookId("book-b")
private val bookC = BookId("book-c")

private const val BOOK_MS = 7_200_000L

/** How long the book plays on after an offer of Undo has ended: enough for the player to save its place again. */
private const val PLAYED_ON = 14_000L

/** The day the listener says they finished the book. */
private const val FINISH_DAY = 5_000L

/**
 * What the next jump's Undo returns to once the offer from the one before has ended. That Undo is gone with its offer,
 * so the next one goes back to the place and the finish the book has at that moment. The player saves its own place all
 * the while, which must not pass for the ending never having happened.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JumpUndoEndsTest :
    FunSpec({
        [false, true].forEach { onAndroid ->
            val platform = if (onAndroid) "Android" else "the web"

            JumpEnding.entries.forEach { ending ->
                [bookB, bookC].forEach { next ->
                    [true, false].forEach { isPlaying ->
                        val state = if (isPlaying) "playing" else "paused"
                        val into = if (next == bookB) "the same book" else "another book"
                        test("on $platform, ${ending.words}, $state: Undo of a jump into $into goes back to that moment") {
                            jumpSpec(serviceSaves = onAndroid) {
                                if (onAndroid) startService()
                                savePlace(bookB, PLACE_IN_B)
                                playing(bookA, PLACE_IN_A)
                                val first = jump.jump(bookB, JUMPED_TO)
                                settle()
                                heard(PLAYED_ON)
                                if (!isPlaying) pause()

                                end(ending, first, isPlaying)
                                if (isPlaying) heard(PLAYED_ON)
                                val left = place(bookB)
                                val second = jump.jump(next, LATER_JUMP_TO)
                                settle()
                                heard(PLAYED_ON)
                                second.undo()
                                settle()

                                place(bookB).run { [positionMs, isFinished] } shouldBe
                                    [left.positionMs, ending == JumpEnding.FINISHED]
                                place(bookB).finishedAt shouldBe left.finishedAt
                                session.session.currentBookId shouldBe bookB
                                session.session.positionMs.value shouldBe left.positionMs
                                manager.playing.value shouldBe isPlaying
                            }
                        }
                    }
                }
            }

            test("on $platform, a finished book that plays on is still finished after a jump into another and Undo") {
                jumpSpec(serviceSaves = onAndroid) {
                    if (onAndroid) startService()
                    playing(bookA, PLACE_IN_A)
                    val _ = positions.markComplete(bookA, startedAt = 2_000L, finishedAt = FINISH_DAY)
                    heard(PLAYED_ON)

                    val undo = jump.jump(bookB, JUMPED_TO)
                    settle()
                    heard(PLAYED_ON)
                    undo.undo()
                    settle()
                    session.session.positionMs.value shouldBe PLACE_IN_A + PLAYED_ON
                    heard(PLAYED_ON)

                    session.session.currentBookId shouldBe bookA
                    manager.playing.value shouldBe true
                    place(bookA).run { [positionMs, isFinished, finishedAt, startedAt] } shouldBe
                        [PLACE_IN_A + 2 * PLAYED_ON, true, FINISH_DAY, 2_000L]
                }
            }

            test("on $platform, a jump inside a finished book that plays on begins a re-listen, and Undo ends it") {
                jumpSpec(serviceSaves = onAndroid) {
                    if (onAndroid) startService()
                    playing(bookA, PLACE_IN_A)
                    val _ = positions.markComplete(bookA, startedAt = 2_000L, finishedAt = FINISH_DAY)
                    heard(PLAYED_ON)

                    val undo = jump.jump(bookA, JUMPED_TO)
                    settle()
                    heard(PLAYED_ON)
                    place(bookA).run { [positionMs, isFinished] } shouldBe [JUMPED_TO + PLAYED_ON, false]

                    undo.undo()
                    settle()
                    heard(PLAYED_ON)

                    manager.playing.value shouldBe true
                    place(bookA).run { [positionMs, isFinished, finishedAt, startedAt] } shouldBe
                        [PLACE_IN_A + 2 * PLAYED_ON, true, FINISH_DAY, 2_000L]
                }
            }

            test("on $platform, Undo leaves the place a tablet got to before sync brought it, when the book was played") {
                jumpSpec(serviceSaves = onAndroid) {
                    if (onAndroid) startService()
                    savePlace(bookB, PLACE_IN_B)
                    val undo = jump.jump(bookB, JUMPED_TO)
                    settle()
                    heard(PLAYED_ON)
                    val stands = standing(undo)
                    playing(bookA, PLACE_IN_A)
                    server.places[bookB] = serverPlace(PLACE_ON_TABLET, lastPlayedAt = NEWEST)
                    stands() shouldBe true

                    session.session.playBook(bookB, null)
                    settle()
                    heard(PLAYED_ON)
                    stands() shouldBe false
                    undo.undo()
                    settle()

                    place(bookB).positionMs shouldBe PLACE_ON_TABLET + PLAYED_ON
                    session.session.currentBookId shouldBe bookB
                }
            }

            test("on $platform, Undo goes back to the place a tablet got to before sync brought it, after two jumps") {
                jumpSpec(serviceSaves = onAndroid) {
                    if (onAndroid) startService()
                    savePlace(bookB, PLACE_IN_B)
                    val _ = jump.jump(bookB, JUMPED_TO)
                    settle()
                    heard(PLAYED_ON)
                    playing(bookA, PLACE_IN_A)
                    server.places[bookB] = serverPlace(PLACE_ON_TABLET, lastPlayedAt = NEWEST)

                    val second = jump.jump(bookB, LATER_JUMP_TO)
                    settle()
                    heard(PLAYED_ON)
                    second.undo()
                    settle()

                    place(bookB).positionMs shouldBe PLACE_ON_TABLET
                    session.session.currentBookId shouldBe bookA
                }
            }

            test("on $platform, the server's own copy of the jump's save, however late its time, doesn't end the offer") {
                jumpSpec(serviceSaves = onAndroid) {
                    if (onAndroid) startService()
                    savePlace(bookB, PLACE_IN_B)
                    val undo = jump.jump(bookB, JUMPED_TO)
                    settle()
                    heard(PLAYED_ON)
                    val stands = standing(undo)
                    playing(bookA, PLACE_IN_A)
                    server.places[bookB] = serverPlace(place(bookB).positionMs, lastPlayedAt = NEWEST)

                    session.session.playBook(bookB, null)
                    settle()
                    heard(PLAYED_ON)

                    stands() shouldBe true
                    undo.undo()
                    settle()
                    place(bookB).positionMs shouldBe PLACE_IN_B
                }
            }

            test("on $platform, a jump inside a book paused for a while starts exactly where it says") {
                jumpSpec(serviceSaves = onAndroid, autoRewinds = true) {
                    if (onAndroid) startService()
                    playing(bookA, PLACE_IN_A)
                    pause()
                    idle(5 * HEARD_TO_SETTLE_MS)

                    val _ = jump.jump(bookA, JUMPED_TO)
                    settle()

                    session.session.positionMs.value shouldBe JUMPED_TO
                    place(bookA).positionMs shouldBe JUMPED_TO
                }
            }

            test("on $platform, plain Play after a while still starts a little earlier, after a jump too") {
                jumpSpec(serviceSaves = onAndroid, autoRewinds = true) {
                    if (onAndroid) startService()
                    playing(bookA, PLACE_IN_A)
                    val _ = jump.jump(bookA, JUMPED_TO)
                    settle()
                    pause()
                    idle(5 * HEARD_TO_SETTLE_MS)

                    session.session.playPause()
                    testScope.runCurrent()

                    session.session.positionMs.value shouldBe JUMPED_TO - autoRewindMs(5 * HEARD_TO_SETTLE_MS)
                }
            }
        }

        test("on the web, a plain seek inside a finished book that plays on leaves it finished") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                val _ = positions.markComplete(bookA, startedAt = 2_000L, finishedAt = FINISH_DAY)

                session.session.seekTo(JUMPED_TO)
                settle()
                heard(PLAYED_ON)

                place(bookA).run { [positionMs, isFinished] } shouldBe [JUMPED_TO + PLAYED_ON, true]
            }
        }

        test("on Android, waiting for audio twice after Undo leaves the book finished, and a real start does not") {
            jumpSpec(serviceSaves = true) {
                startService()
                playing(bookA, PLACE_IN_A)
                val _ = positions.markComplete(bookA, startedAt = 2_000L, finishedAt = FINISH_DAY)
                val undo = jump.jump(bookA, JUMPED_TO)
                settle()
                heard(PLAYED_ON)
                undo.undo()
                settle()

                repeat(2) {
                    heard(PLAYED_ON)
                    waitForAudio()
                }
                place(bookA).run { [positionMs, isFinished] } shouldBe [PLACE_IN_A + 2 * PLAYED_ON, true]

                pause()
                session.session.playPause()
                testScope.runCurrent()
                place(bookA).isFinished shouldBe false
            }
        }

        test("a book marked finished while the jump into it loads goes back to finished") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                server.hold()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                val _ = positions.markComplete(bookB, startedAt = null, finishedAt = FINISH_DAY)
                server.release()
                testScope.runCurrent()
                heard(PLAYED_ON)

                undo.undo()
                testScope.runCurrent()

                place(bookB).run { [positionMs, isFinished, finishedAt] } shouldBe [PLACE_IN_B, true, FINISH_DAY]
                session.session.currentBookId shouldBe bookA
            }
        }

        test("an offer that has ended stays ended, whatever the player saves after") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val first = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(PLAYED_ON)
                val _ = positions.markComplete(bookB, startedAt = null, finishedAt = FINISH_DAY)
                heard(PLAYED_ON)
                val stands = standing(first)

                stands() shouldBe false
                first.canUndo() shouldBe false
                first.undo()
                testScope.runCurrent()
                place(bookB).run { [positionMs, isFinished] } shouldBe [JUMPED_TO + 2 * PLAYED_ON, true]
            }
        }

        test("a finished book paused after the jump goes back to its place and stays quiet") {
            jumpSpec {
                playing(bookB, PLACE_IN_B)
                val _ = positions.markComplete(bookB, startedAt = null, finishedAt = FINISH_DAY)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(PLAYED_ON)
                pause()

                undo.undo()
                testScope.runCurrent()

                place(bookB).run { [positionMs, isFinished] } shouldBe [PLACE_IN_B, true]
                manager.playing.value shouldBe false
            }
        }

        test("after the app was closed, the next jump's Undo goes back to where the book was then") {
            runTest {
                val db = createInMemoryTestDatabase(StandardTestDispatcher(testScheduler))
                seedBooks(db)
                try {
                    withRig(db) {
                        savePlace(bookB, PLACE_IN_B)
                        val _ = jump.jump(bookB, JUMPED_TO)
                        testScope.runCurrent()
                        heard(PLAYED_ON)
                    }
                    withRig(db) {
                        val undo = jump.jump(bookB, LATER_JUMP_TO)
                        testScope.runCurrent()
                        heard(PLAYED_ON)
                        undo.undo()
                        testScope.runCurrent()

                        place(bookB).positionMs shouldBe JUMPED_TO + PLAYED_ON
                    }
                } finally {
                    db.close()
                }
            }
        }

        test("a save that says nothing of the place doesn't hide the newer one the server has") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                server.places[bookB] = serverPlace(PLACE_ON_TABLET, lastPlayedAt = NEWEST)
                server.hold()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                tracker.savePositionNow(bookB, PLACE_IN_B, BOOK_MS)
                tracker.onSpeedChanged(bookB, PLACE_IN_B, newSpeed = 1.5f)
                testScope.runCurrent()
                server.release()
                testScope.runCurrent()
                heard(PLAYED_ON)

                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_ON_TABLET
            }
        }

        test("a book left paused by Undo never overwrites where another device gets to after") {
            jumpSpec {
                playing(bookB, PLACE_IN_B)
                pause()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(PLAYED_ON)
                undo.undo()
                testScope.runCurrent()
                place(bookB).positionMs shouldBe PLACE_IN_B
                savePlace(bookB, PLACE_ON_TABLET, lastPlayedAt = NEWEST)

                tracker.savePositionNow(bookB, PLACE_IN_B, BOOK_MS)
                session.session.closeBook()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_ON_TABLET
            }
        }

        [true, false].forEach { isPlaying ->
            val state = if (isPlaying) "playing" else "paused"
            test("a caller waiting for the book jumped to hears at once that Undo went back to another, $state") {
                jumpSpec {
                    savePlace(bookB, PLACE_IN_B)
                    playing(bookA, PLACE_IN_A)
                    if (!isPlaying) pause()
                    server.hold()
                    val undo = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()
                    val start = CallerStart(bookB)
                    session.session.playBookFor(start)
                    testScope.runCurrent()
                    start.hasEnded shouldBe false

                    undo.undo()
                    testScope.runCurrent()

                    start.hasEnded shouldBe true
                }
            }
        }

        test("a caller waiting for a book hears at once that Undo paused it again") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                pause()
                val undo = jump.jump(bookA, JUMPED_TO)
                testScope.runCurrent()
                val start = CallerStart(bookA)
                session.session.playBookFor(start)
                testScope.runCurrent()
                start.hasEnded shouldBe false

                undo.undo()
                testScope.runCurrent()

                manager.playing.value shouldBe false
                start.hasEnded shouldBe true
            }
        }

        test("closing the offer leaves the jump standing, and its Undo does nothing") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(PLAYED_ON)

                undo.letGo()
                undo.undo()
                testScope.runCurrent()

                withClue("still in the book") { session.session.currentBookId shouldBe bookB }
                place(bookB).positionMs shouldBe JUMPED_TO + PLAYED_ON
            }
        }
    })

/** How an offer of Undo ends, other than with the next jump. */
private enum class JumpEnding(
    val words: String,
) {
    HEARD_A_MINUTE("after a minute heard"),
    CLOSED("after the offer was closed"),
    OVERTAKEN("after another device got further"),
    FINISHED("after the book was marked finished"),
    UNFINISHED("after its progress was cleared"),
    SIGNED_OUT("after signing out and in again"),
    BOOK_GONE("after the book left the library and came back"),
    UNDONE("after that jump was undone"),
}

/** Ends the offer of [undo] by [ending], and leaves B playing or paused as [isPlaying] says. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun JumpRig.end(
    ending: JumpEnding,
    undo: JumpUndo,
    isPlaying: Boolean,
) {
    val stands = standing(undo)
    when (ending) {
        JumpEnding.HEARD_A_MINUTE -> {
            if (!isPlaying) session.session.playPause()
            testScope.runCurrent()
            heard(HEARD_TO_SETTLE_MS)
            if (!isPlaying) pause()
        }

        JumpEnding.CLOSED -> {
            undo.letGo()
        }

        JumpEnding.OVERTAKEN -> {
            savePlace(bookB, PLACE_ON_TABLET, lastPlayedAt = NEWEST)
            stands() shouldBe false
        }

        JumpEnding.FINISHED -> {
            val _ = positions.markComplete(bookB, startedAt = null, finishedAt = FINISH_DAY)
            stands() shouldBe false
        }

        JumpEnding.UNFINISHED -> {
            val _ = positions.discardProgress(bookB)
            stands() shouldBe false
        }

        JumpEnding.SIGNED_OUT -> {
            session.session.signOut()
            stands() shouldBe false
            playAgain(isPlaying)
        }

        JumpEnding.BOOK_GONE -> {
            val library = session.books.currentBooks()
            session.books.setBooks(library.filterNot { it.id == bookB })
            stands() shouldBe false
            session.books.setBooks(library)
            playAgain(isPlaying)
        }

        JumpEnding.UNDONE -> {
            undo.undo()
            testScope.runCurrent()
            playAgain(isPlaying)
        }
    }
}

/** B is played from its saved place, and paused there unless [isPlaying]. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun JumpRig.playAgain(isPlaying: Boolean) {
    testScope.runCurrent()
    session.session.playBook(bookB, null)
    settle()
    heard(PLAYED_ON)
    if (!isPlaying) pause()
}
