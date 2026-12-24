package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakePlayer
import com.calypsan.listenup.client.test.fake.UP_TO_DATE_SERVER
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

private const val BOOK_MS = 7_200_000L

private val bookA = BookId("book-a")
private val bookB = BookId("book-b")
private val bookC = BookId("book-c")

/**
 * A jump out of the listening history and its Undo, through the real [PlayerSession], [ManagedPlayerEngine],
 * [PlaybackManagerImpl], [PlaybackPreparer] and [ProgressTracker], saving to a real Room table. Only the audio is fake.
 *
 * The danger is a save of the book being left that lands after its place was put back. Every platform makes one: the
 * pause of the outgoing book, reported by Android's service whenever it gets to it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaceJumpTest :
    FunSpec({
        test("Undo puts the other book back and returns to the one that was playing") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)

                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                manager.currentBookId.value shouldBe bookB
                player.advancePosition(GOT_TO)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookA
                session.loaded.phase shouldBe PlayerPhase.Playing
                session.session.positionMs.value shouldBe PLACE_IN_A
            }
        }

        test("a save of the book being left that lands after Undo changes nothing") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                undo.undo()
                testScope.runCurrent()

                tracker.onPlaybackPaused(bookB, GOT_TO, speed = 1f, durationMs = BOOK_MS)
                tracker.onPositionUpdate(bookB, GOT_TO, speed = 1f)
                tracker.onMeasuredGain(bookB, GOT_TO, gainDb = -3f)
                tracker.savePositionNow(bookB, GOT_TO, durationMs = BOOK_MS)
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
            }
        }

        test("a save already on its way when Undo is pressed loses to the place put back") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()

                tracker.onPlaybackPaused(bookB, GOT_TO, speed = 1f, durationMs = BOOK_MS)
                undo.undo()
                tracker.onPlaybackPaused(bookB, GOT_TO, speed = 1f, durationMs = BOOK_MS)
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
            }
        }

        test("the next real listen of the book saves again") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                undo.undo()
                testScope.runCurrent()

                playing(bookB, PLACE_IN_B + 60_000)
                session.session.playPause()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B + 60_000
            }
        }

        test("Undo while the book is still loading leaves it untouched") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)

                jump.jump(bookB, JUMPED_TO).undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookA
                session.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        test("Undo into a finished book puts its finish and its dates back, even when its start is reported late") {
            jumpSpec {
                savePlace(bookB, BOOK_MS, finishedAt = 5_000L, startedAt = 2_000L)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                place(bookB).isFinished shouldBe false

                undo.undo()
                tracker.onPlaybackStarted(bookB, JUMPED_TO, speed = 1f, durationMs = BOOK_MS)
                testScope.runCurrent()

                place(bookB).run { [positionMs, isFinished, finishedAt, startedAt] } shouldBe
                    [BOOK_MS, true, 5_000L, 2_000L]
            }
        }

        // A server that was never asked supports nothing, as one too old for the feature does.
        [
            UndoOffer("a server that can't undo a re-listen", canUndoRelisten = false, isFinished = true, offered = false),
            UndoOffer("a server that can't undo a re-listen", canUndoRelisten = false, isFinished = false, offered = true),
            UndoOffer("a server that can", canUndoRelisten = true, isFinished = true, offered = true),
            UndoOffer("a server that can", canUndoRelisten = true, isFinished = false, offered = true),
        ].forEach { case ->
            test("with ${case.server}, a jump into ${case.book} ${case.answer}") {
                jumpSpec {
                    if (!case.canUndoRelisten) support.serverAbilities.value = null
                    savePlace(bookB, PLACE_IN_B, finishedAt = 5_000L.takeIf { case.isFinished })
                    playing(bookA, PLACE_IN_A)

                    val undo = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()

                    undo.canUndo() shouldBe case.offered
                }
            }
        }

        test("a jump of under a minute inside the playing book offers Undo on an older server too") {
            jumpSpec {
                support.serverAbilities.value = null
                playing(bookA, PLACE_IN_A)

                val undo = jump.jump(bookA, PLACE_IN_A - 30_000)
                // A screen hears of it at once, on the main thread, and may well be ahead of the read.
                val offered = session.scope.async(Dispatchers.Unconfined) { undo.awaitPlaying() && undo.canUndo() }
                testScope.runCurrent()
                heard(1_000)

                offered.await() shouldBe true
            }
        }

        test("a book finished on another device is a finish to put back too") {
            jumpSpec {
                support.serverAbilities.value =
                    UP_TO_DATE_SERVER.copy(features = UP_TO_DATE_SERVER.features - ServerFeature.UNDO_RELISTEN.wireKey)
                savePlace(bookB, PLACE_IN_B)
                server.places[bookB] = serverPlace(BOOK_MS, lastPlayedAt = NEWEST, finishedAt = 9_000L)
                playing(bookA, PLACE_IN_A)

                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()

                undo.canUndo() shouldBe false
            }
        }

        test("an offer of Undo stands while the listener listens on, and to another book") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val stands = standing(jump.jump(bookB, JUMPED_TO))
                testScope.runCurrent()

                heard(5 * HEARD_TO_SETTLE_MS)
                stands() shouldBe true
                playing(bookC, PLACE_IN_A)
                stands() shouldBe true
            }
        }

        test("an offer of Undo goes when another device listens on in the book, or it is marked finished") {
            val overtakes: List<suspend JumpRig.() -> Unit> =
                [
                    { savePlace(bookB, PLACE_ON_TABLET, lastPlayedAt = NEWEST) },
                    { val _ = positions.markComplete(bookB, startedAt = null, finishedAt = 5_000L) },
                ]
            overtakes.forEach { overtake ->
                jumpSpec {
                    savePlace(bookB, PLACE_IN_B)
                    val stands = standing(jump.jump(bookB, JUMPED_TO))
                    testScope.runCurrent()
                    heard(10_000)
                    session.session.playPause()
                    stands() shouldBe true

                    overtake()

                    stands() shouldBe false
                }
            }
        }

        test("an offer of Undo stands when a newer place turns up while the book loads: Undo goes back to that") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                server.hold()
                val undo = jump.jump(bookB, JUMPED_TO)
                val stands = standing(undo)
                stands() shouldBe true
                savePlace(bookB, PLACE_ON_TABLET, lastPlayedAt = NEWEST)
                stands() shouldBe true
                server.release()
                stands() shouldBe true
                heard(10_000)
                stands() shouldBe true

                undo.undo()
                testScope.runCurrent()
                place(bookB).positionMs shouldBe PLACE_ON_TABLET
            }
        }

        listOf<Pair<String, JumpRig.(JumpUndo) -> Unit>>(
            "Undo" to { it.undo() },
            "Close" to { session.session.closeBook() },
            "a server that can't be reached" to {
                server.fails = true
                server.release()
            },
        ).forEach { [how, end] ->
            test("in a browser, the playing book keeps its place when the one played next never starts: $how") {
                jumpSpec(inBrowser = true) {
                    savePlace(bookB, PLACE_IN_B)
                    val undo = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()
                    player.advancePosition(GOT_TO)
                    testScope.runCurrent()
                    playing(bookA, PLACE_IN_A)

                    server.hold()
                    session.session.playBook(bookB, null)
                    testScope.runCurrent()
                    end(undo)
                    testScope.runCurrent()
                    place(bookA).positionMs shouldBe PLACE_IN_A
                }
            }
        }

        test("in a browser, the last seconds of the playing book are saved as another is asked for") {
            jumpSpec(inBrowser = true) {
                playing(bookA, PLACE_IN_A)
                heard(4_000)

                server.hold()
                session.session.playBook(bookB, null)
                testScope.runCurrent()

                place(bookA).positionMs shouldBe PLACE_IN_A + 4_000
            }
        }

        [
            "Retry" to { rig: JumpRig -> rig.session.session.retry() },
            "Dismiss, then Play" to { rig: JumpRig ->
                rig.session.session.dismissError()
                // Media3 stays idle after a failure: a pause changes nothing there.
                rig.player.emitState(PlaybackState.Idle)
                rig.testScope.runCurrent()
                rig.session.session.playPause()
            },
        ].forEach { [how, playAgain] ->
            [true, false].forEach { isPaused ->
                val outcome = if (isPaused) "paused is a new listen" else "playing goes on"
                test("a finished book whose player failed while $outcome: $how") {
                    jumpSpec {
                        playing(bookA, PLACE_IN_A)
                        positions.markComplete(bookA)
                        testScope.runCurrent()
                        if (isPaused) pause()
                        player.emitState(PlaybackState.Error(PlaybackError.CouldNotStart()))
                        testScope.runCurrent()
                        session.session.brokenOffBookId shouldBe bookA.takeUnless { isPaused }

                        playAgain(this)
                        testScope.runCurrent()

                        session.loaded.phase shouldBe PlayerPhase.Playing
                        session.session.brokenOffBookId shouldBe null
                        player.calls.last { it is FakePlayer.Call.SeekTo } shouldBe FakePlayer.Call.SeekTo(PLACE_IN_A)
                        place(bookA).run { [positionMs, isFinished] } shouldBe [PLACE_IN_A, !isPaused]
                    }
                }
            }
        }

        test("a move made while a finished book's player had failed mid-listen keeps it finished") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                positions.markComplete(bookA)
                player.emitState(PlaybackState.Error(PlaybackError.CouldNotStart()))
                testScope.runCurrent()

                session.session.seekTo(PLACE_IN_B)
                session.session.retry()
                testScope.runCurrent()

                session.session.positionMs.value shouldBe PLACE_IN_B
                place(bookA).isFinished shouldBe true
            }
        }

        test("Undo before the server has answered leaves another device's newer place the newest") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                player.advancePosition(GOT_TO)
                testScope.runCurrent()
                playing(bookA, PLACE_IN_A)
                // The stamps are from the real clock: Undo has to be pressed after the tablet listened.
                val tabletPlayedAt = place(bookB).lastPlayedAt.shouldNotBeNull() + 5
                server.places[bookB] = serverPlace(PLACE_ON_TABLET, lastPlayedAt = tabletPlayedAt)
                withContext(Dispatchers.Default) { delay(20) }

                server.hold()
                session.session.playBook(bookB, null)
                testScope.runCurrent()
                undo.undo()
                testScope.runCurrent()

                withClue("no answer, so the listener's own place is back") { place(bookB).positionMs shouldBe PLACE_IN_B }
                tabletPlayedAt shouldBeGreaterThan place(bookB).lastPlayedAt.shouldNotBeNull()
                tabletPlayedAt shouldBeGreaterThan queued(bookB).lastPlayedAt
            }
        }

        test("Retry goes on with a book that was marked finished while it played, and it stays finished") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                positions.markComplete(bookA)
                testScope.runCurrent()
                player.emitState(PlaybackState.Error(PlaybackError.CouldNotStart()))
                testScope.runCurrent()
                session.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.CouldNotStart())

                session.session.retry()
                testScope.runCurrent()

                session.loaded.phase shouldBe PlayerPhase.Playing
                session.session.positionMs.value shouldBe PLACE_IN_A
                place(bookA).run { [isFinished, positionMs] } shouldBe [true, PLACE_IN_A]
                heard(20_000)
                place(bookA).isFinished shouldBe true
                queued(bookA).finished shouldBe true
            }
        }

        test("an offer of Undo goes when its book leaves the library") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val stands = standing(jump.jump(bookB, JUMPED_TO))
                stands() shouldBe true

                session.books.setBooks(session.books.currentBooks().filterNot { it.id == bookB })

                stands() shouldBe false
            }
        }

        test("an offer of Undo goes when the listener signs out, and can't reach the next one's books") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val undo = jump.jump(bookB, JUMPED_TO)
                val stands = standing(undo)
                stands() shouldBe true

                changeListener()
                savePlace(bookB, PLACE_ON_TABLET)

                stands() shouldBe false
                undo.undo()
                testScope.runCurrent()
                place(bookB).positionMs shouldBe PLACE_ON_TABLET
            }
        }

        test("an offer of Undo goes as sign-out begins, before the account is gone, but not when the book is closed") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val undo = jump.jump(bookB, JUMPED_TO)
                val stands = standing(undo)
                session.session.closeBook()
                stands() shouldBe true

                session.session.signOut()
                stands() shouldBe false

                val left = place(bookB).positionMs
                undo.undo()
                testScope.runCurrent()
                place(bookB).positionMs shouldBe left
            }
        }

        test("an Undo still under way as the next listener signs in leaves their book alone") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(10_000)
                session.session.playPause()
                testScope.runCurrent()
                val left = place(bookB).positionMs
                left shouldNotBe PLACE_IN_B

                undo.undo()
                session.auth.authState.value = AuthState.Authenticated(UserId("u2"), SessionId("s2"))
                testScope.runCurrent()

                place(bookB).positionMs shouldBe left
            }
        }

        test("the next listener's jump goes back to their own place, not the last one's") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val _ = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                changeListener()
                savePlace(bookB, PLACE_ON_TABLET)

                val undo = jump.jump(bookB, LATER_JUMP_TO)
                testScope.runCurrent()
                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_ON_TABLET
            }
        }

        test("a finished book that was the loaded one goes back to finished, at rest") {
            jumpSpec {
                savePlace(bookB, BOOK_MS, finishedAt = 5_000L, startedAt = 2_000L)
                session.loadedBooks.setLoaded(bookB)
                testScope.runCurrent()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                place(bookB).isFinished shouldBe true
                session.loaded.bookId shouldBe bookB
                session.loaded.phase shouldBe PlayerPhase.Finished
                manager.playing.value shouldBe false
            }
        }

        test("a book with no saved place goes back to not started") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe 0L
                db
                    .playbackPositionDao()
                    .observeContinueListeningCandidates()
                    .first()
                    .map { it.bookId } shouldBe [bookA]
            }
        }

        test("a jump inside the playing book goes back and plays on") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookA, JUMPED_TO)
                testScope.runCurrent()
                session.session.positionMs.value shouldBe JUMPED_TO

                undo.undo()
                testScope.runCurrent()

                session.session.positionMs.value shouldBe PLACE_IN_A
                session.loaded.phase shouldBe PlayerPhase.Playing
                place(bookA).positionMs shouldBe PLACE_IN_A
            }
        }

        test("a jump inside the paused book goes back and stays paused") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                session.session.playPause()
                testScope.runCurrent()
                val undo = jump.jump(bookA, JUMPED_TO)
                testScope.runCurrent()
                session.loaded.phase shouldBe PlayerPhase.Playing

                undo.undo()
                testScope.runCurrent()

                session.session.positionMs.value shouldBe PLACE_IN_A
                session.loaded.phase shouldBe PlayerPhase.Paused
                place(bookA).positionMs shouldBe PLACE_IN_A
            }
        }

        test("another book that was paused is shown again, still paused") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                session.session.playPause()
                testScope.runCurrent()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookA
                manager.playing.value shouldBe false
                session.session.positionMs.value shouldBe PLACE_IN_A
            }
        }

        test("with nothing loaded before, the book rests paused at its own place") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookB
                manager.playing.value shouldBe false
                session.session.positionMs.value shouldBe PLACE_IN_B
            }
        }

        test("once the listener has moved on to a third book, Undo leaves the player alone") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                playing(bookC, 42_000)

                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookC
                session.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        test("a jump loses a place only when the book is under way somewhere else") {
            jumpSpec {
                savePlace(bookA, PLACE_IN_A)
                savePlace(bookC, BOOK_MS, finishedAt = 5_000L)

                jump.placeLostBy(bookA, JUMPED_TO) shouldBe PLACE_IN_A
                jump.placeLostBy(bookA, PLACE_IN_A).shouldBeNull()
                jump.placeLostBy(bookB, JUMPED_TO).shouldBeNull()
                jump.placeLostBy(bookC, JUMPED_TO).shouldBeNull()

                playing(bookA, PLACE_IN_A + 90_000)
                jump.placeLostBy(bookA, JUMPED_TO) shouldBe PLACE_IN_A + 90_000
            }
        }

        test("a second Undo does nothing") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookA, JUMPED_TO)
                testScope.runCurrent()
                undo.undo()
                testScope.runCurrent()
                player.advancePosition(PLACE_IN_A + 90_000)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                session.session.positionMs.value shouldBe PLACE_IN_A + 90_000
            }
        }

        // ── The place it jumped to is the listener's word ─────────────────────────────────────────────

        test("the place jumped to is newer than the one it left, at once, here and in what the server is told") {
            [null, 5_000L].forEach { finishedAt ->
                jumpSpec {
                    savePlace(bookB, PLACE_IN_B, finishedAt = finishedAt)
                    val _ = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()

                    val row = place(bookB)
                    [row.positionMs, row.isFinished] shouldBe [JUMPED_TO, false]
                    row.lastPlayedAt.shouldNotBeNull() shouldBeGreaterThan 3_000L
                    val sent = queued(bookB)
                    sent.positionMs shouldBe JUMPED_TO
                    sent.lastPlayedAt shouldBeGreaterThan 3_000L
                }
            }
        }

        test("plain Play claims nothing, even after a jump that never started") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                server.hold()
                val _ = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                session.session.closeBook()
                server.release()
                testScope.runCurrent()

                session.session.playBook(bookB, null)
                testScope.runCurrent()

                place(bookB).run { [positionMs, lastPlayedAt] } shouldBe [PLACE_IN_B, 3_000L]
            }
        }

        // ── Whether it plays from there ───────────────────────────────────────────────────────────────

        test("a jump plays once sound has moved on from its place, and not while it only loads or stalls") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                server.hold()
                val answer = playsFrom(jump.jump(bookB, JUMPED_TO))
                testScope.runCurrent()
                answer.isCompleted shouldBe false

                server.release()
                testScope.runCurrent()
                answer.isCompleted shouldBe false

                heard(500)
                answer.await() shouldBe true
            }
        }

        test("a jump inside the playing book plays once sound has moved on from its place") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                val answer = playsFrom(jump.jump(bookA, JUMPED_TO))
                testScope.runCurrent()
                answer.isCompleted shouldBe false

                heard(500)
                answer.await() shouldBe true
            }
        }

        test("a jump to the very end plays, though the book is over at once") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                val answer = playsFrom(jump.jump(bookB, BOOK_MS))
                testScope.runCurrent()
                tracker.onBookFinished(bookB, BOOK_MS, durationMs = BOOK_MS)
                player.emitState(PlaybackState.Ended)
                testScope.runCurrent()

                answer.await() shouldBe true
            }
        }

        test("a jump that is undone, overtaken by another, or left for another book never plays") {
            val overtakenBy: List<JumpRig.(JumpUndo) -> Unit> =
                [
                    { it.undo() },
                    { val _ = jump.jump(bookB, LATER_JUMP_TO) },
                    { session.session.playBook(bookC, null) },
                ]
            overtakenBy.forEach { overtake ->
                jumpSpec {
                    savePlace(bookB, PLACE_IN_B)
                    server.hold()
                    val undo = jump.jump(bookB, JUMPED_TO)
                    val answer = playsFrom(undo)
                    testScope.runCurrent()

                    overtake(undo)
                    server.release()
                    testScope.runCurrent()

                    answer.await() shouldBe false
                }
            }
        }

        test("undoing an older jump into another book leaves the newest one to play") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                savePlace(bookC, PLACE_IN_B)
                val older = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                val answer = playsFrom(jump.jump(bookC, JUMPED_TO))
                older.undo()
                testScope.runCurrent()

                heard(500)
                answer.await() shouldBe true
            }
        }

        test("a jump that never starts gives up waiting") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                server.hold()
                playsFrom(jump.jump(bookB, JUMPED_TO)).await() shouldBe false
                server.release()
            }
        }

        // ── More than one tap ─────────────────────────────────────────────────────────────────────────

        test("a second tap while the book loads changes nothing about Undo, and the book saves again later") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val _ = jump.jump(bookB, JUMPED_TO)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                player.advancePosition(GOT_TO)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookA
                session.loaded.phase shouldBe PlayerPhase.Playing
                savesAgain(bookB)
            }
        }

        test("a second tap while the book is known to be loading, then Undo while it still is, keeps the place") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                server.hold()
                val _ = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()

                undo.undo()
                server.release()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookA
                savesAgain(bookB)
            }
        }

        test("Play, a jump while that loads, and Undo once it plays: the book plays from its own place and saves") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                server.hold()
                session.session.playBook(bookB, null)
                testScope.runCurrent()
                val undo = jump.jump(bookB, JUMPED_TO)
                server.release()
                testScope.runCurrent()
                player.advancePosition(GOT_TO)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                session.loaded.phase shouldBe PlayerPhase.Playing
                session.session.positionMs.value shouldBe PLACE_IN_B
                place(bookB).positionMs shouldBe PLACE_IN_B
                player.advancePosition(PLACE_IN_B + 60_000)
                testScope.runCurrent()
                place(bookB).positionMs shouldBe PLACE_IN_B + 60_000
            }
        }

        test("Play, a jump while that loads, and Undo while it still does: the book plays from its own place") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                server.hold()
                session.session.playBook(bookB, null)
                testScope.runCurrent()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()

                undo.undo()
                server.release()
                testScope.runCurrent()

                session.loaded.phase shouldBe PlayerPhase.Playing
                session.session.positionMs.value shouldBe PLACE_IN_B
                place(bookB).positionMs shouldBe PLACE_IN_B
            }
        }

        test("two jumps in one book: either Undo returns to the place before the first, and the other does nothing more") {
            [true, false].forEach { newestFirst ->
                jumpSpec {
                    savePlace(bookB, PLACE_IN_B)
                    playing(bookA, PLACE_IN_A)
                    val first = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()
                    player.advancePosition(GOT_TO)
                    testScope.runCurrent()
                    val second = jump.jump(bookB, LATER_JUMP_TO)
                    testScope.runCurrent()

                    val inOrder = if (newestFirst) [second, first] else [first, second]
                    inOrder.first().undo()
                    testScope.runCurrent()
                    place(bookB).positionMs shouldBe PLACE_IN_B
                    session.loaded.bookId shouldBe bookA

                    inOrder.last().undo()
                    testScope.runCurrent()
                    place(bookB).positionMs shouldBe PLACE_IN_B
                    session.loaded.bookId shouldBe bookA
                    session.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        test("two jumps inside the playing book return to where it was before the first") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                val _ = jump.jump(bookA, JUMPED_TO)
                testScope.runCurrent()
                val second = jump.jump(bookA, LATER_JUMP_TO)
                testScope.runCurrent()

                second.undo()
                testScope.runCurrent()

                session.session.positionMs.value shouldBe PLACE_IN_A
                place(bookA).positionMs shouldBe PLACE_IN_A
                session.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        test("a minute heard at the new place makes it the listener's, and the older Undo still reaches further back") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val first = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(60_000)
                val second = jump.jump(bookB, LATER_JUMP_TO)
                testScope.runCurrent()

                second.undo()
                testScope.runCurrent()
                session.session.positionMs.value shouldBe JUMPED_TO + 60_000
                place(bookB).positionMs shouldBe JUMPED_TO + 60_000

                first.undo()
                testScope.runCurrent()
                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookA
            }
        }

        test("just under a minute heard is still looking around") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val _ = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(59_000)
                val second = jump.jump(bookB, LATER_JUMP_TO)
                testScope.runCurrent()

                second.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
            }
        }

        test("time spent closed is not heard: a jump after it still goes back to the first place") {
            // Where the service saves, it hears the player stop only once the book is forgotten, and says nothing of it.
            [true, false].forEach { serviceSaves ->
                jumpSpec(serviceSaves) {
                    savePlace(bookB, PLACE_IN_B)
                    val _ = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()
                    if (serviceSaves) tracker.onPlaybackStarted(bookB, JUMPED_TO, speed = 1f, durationMs = BOOK_MS)
                    testScope.runCurrent()
                    heard(29_000)
                    session.session.closeBook()
                    testScope.runCurrent()
                    idle(66_000)

                    val second = jump.jump(bookB, LATER_JUMP_TO)
                    testScope.runCurrent()
                    second.undo()
                    testScope.runCurrent()

                    withClue("the service saves: $serviceSaves") { place(bookB).positionMs shouldBe PLACE_IN_B }
                }
            }
        }

        test("an older Undo cancels the newer ones for its book") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val first = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(60_000)
                val second = jump.jump(bookB, LATER_JUMP_TO)
                testScope.runCurrent()

                first.undo()
                testScope.runCurrent()
                second.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                session.loaded.bookId shouldBe bookA
            }
        }

        test("an old Undo doesn't take the other book back to where it was then") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                playing(bookA, PLACE_IN_A + 1_800_000)
                playing(bookB, GOT_TO)

                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_IN_B
                place(bookA).positionMs shouldBe PLACE_IN_A + 1_800_000
                session.session.positionMs.value shouldBe PLACE_IN_A + 1_800_000
            }
        }

        JumpStart.entries.forEach { start ->
            test("no order of taps loses a place in either book, from $start") {
                runTest {
                    // One database for them all: opening it takes about as long as one order does.
                    val db = createInMemoryTestDatabase(StandardTestDispatcher(testScheduler))
                    seedBooks(db)
                    try {
                        tapOrders(start).forEach { order -> withClue(order) { withRig(db) { tapInOrder(order) } } }
                    } finally {
                        db.close()
                    }
                }
            }
        }

        test("Play pressed right on top of Undo doesn't start the book Undo let go of") {
            [true, false].forEach { wasPlaying ->
                jumpSpec {
                    savePlace(bookB, PLACE_IN_B)
                    playing(bookA, PLACE_IN_A)
                    if (!wasPlaying) session.session.playPause()
                    testScope.runCurrent()
                    val undo = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()
                    heard(4_000)
                    session.session.playPause()
                    testScope.runCurrent()

                    undo.undo()
                    session.session.playPause()
                    testScope.runCurrent()

                    session.session.currentBookId shouldBe bookA
                    [place(bookA).positionMs, place(bookB).positionMs] shouldBe [PLACE_IN_A, PLACE_IN_B]
                }
            }
        }

        // ── A place another device got to ─────────────────────────────────────────────────────────────

        test("Undo goes back to the newer place the server had, not the older one here") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                server.places[bookB] = serverPlace(PLACE_ON_TABLET, lastPlayedAt = 4_000L)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_ON_TABLET
                place(bookB).startedAt shouldBe 1_000L
            }
        }

        test("a book finished on another device goes back to finished, on its day") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                server.places[bookB] = serverPlace(BOOK_MS, lastPlayedAt = 4_000L, finishedAt = 3_900L)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                undo.undo()
                testScope.runCurrent()

                place(bookB).run { [positionMs, isFinished, finishedAt] } shouldBe [BOOK_MS, true, 3_900L]
            }
        }

        test("a newer place that syncs in while the book loads is the one Undo goes back to") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                server.hold()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                savePlace(bookB, PLACE_ON_TABLET, lastPlayedAt = 4_000L)
                server.release()
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                place(bookB).positionMs shouldBe PLACE_ON_TABLET
            }
        }

        test("a book marked finished between two jumps goes back to finished") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val _ = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                session.session.playPause()
                testScope.runCurrent()
                positions.markComplete(bookB, startedAt = null, finishedAt = 5_000L)
                val second = jump.jump(bookB, LATER_JUMP_TO)
                testScope.runCurrent()

                second.undo()
                testScope.runCurrent()

                place(bookB).run { [isFinished, finishedAt] } shouldBe [true, 5_000L]
            }
        }

        test("a paused book another device moved on in goes back to that newer place") {
            jumpSpec {
                playing(bookA, PLACE_IN_A)
                session.session.playPause()
                testScope.runCurrent()
                savePlace(bookA, PLACE_ON_TABLET, lastPlayedAt = NEWEST)
                testScope.runCurrent()
                jump.placeLostBy(bookA, JUMPED_TO) shouldBe PLACE_ON_TABLET
                val undo = jump.jump(bookA, JUMPED_TO)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                place(bookA).positionMs shouldBe PLACE_ON_TABLET
            }
        }

        test("a newer place another device got to while the book was paused after the jump stands, and Undo is too late") {
            [bookA, bookB].forEach { wasPlaying ->
                jumpSpec {
                    savePlace(bookB, PLACE_IN_B)
                    playing(wasPlaying, if (wasPlaying == bookA) PLACE_IN_A else PLACE_IN_B)
                    val undo = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()
                    heard(10_000)
                    session.session.playPause()
                    testScope.runCurrent()
                    savePlace(bookB, PLACE_ON_TABLET, lastPlayedAt = NEWEST)
                    testScope.runCurrent()

                    undo.undo()
                    testScope.runCurrent()

                    place(bookB).run { [positionMs, lastPlayedAt] } shouldBe [PLACE_ON_TABLET, NEWEST]
                    session.session.currentBookId shouldBe wasPlaying
                }
            }
        }

        test("a book marked finished after the jump stays finished") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                heard(10_000)
                session.session.playPause()
                testScope.runCurrent()
                positions.markComplete(bookB, startedAt = null, finishedAt = 5_000L)

                undo.undo()
                testScope.runCurrent()

                place(bookB).run { [isFinished, finishedAt] } shouldBe [true, 5_000L]
                session.session.currentBookId shouldBe bookA
            }
        }

        test("a jump, Undo and the same again, faster than the first jump's save, leaves a paused book where it was") {
            [true, false].forEach { serviceSaves ->
                jumpSpec(serviceSaves) {
                    playing(bookB, PLACE_IN_B)
                    tracker.onPlaybackPaused(bookB, PLACE_IN_B, speed = 1f, durationMs = BOOK_MS)
                    session.session.playPause()
                    testScope.runCurrent()

                    val first = jump.jump(bookB, JUMPED_TO)
                    tracker.onPlaybackStarted(bookB, JUMPED_TO, speed = 1f, durationMs = BOOK_MS)
                    first.undo()
                    val second = jump.jump(bookB, JUMPED_TO)
                    testScope.runCurrent()
                    second.undo()
                    testScope.runCurrent()

                    place(bookB).positionMs shouldBe PLACE_IN_B
                    session.session.positionMs.value shouldBe PLACE_IN_B
                }
            }
        }

        test("a jump that never loaded leaves the row exactly as it was") {
            jumpSpec {
                savePlace(bookB, PLACE_IN_B)
                playing(bookA, PLACE_IN_A)
                server.hold()
                val undo = jump.jump(bookB, JUMPED_TO)
                testScope.runCurrent()
                val before = place(bookB)

                undo.undo()
                testScope.runCurrent()

                place(bookB) shouldBe before
            }
        }

        test("with Android's wiring, a jump inside a paused book is undone in the saved place too") {
            jumpSpec(serviceSaves = true) {
                savePlace(bookA, PLACE_IN_A)
                session.session.playBook(bookA, null)
                testScope.runCurrent()
                session.session.playPause()
                testScope.runCurrent()
                val undo = jump.jump(bookA, JUMPED_TO)
                testScope.runCurrent()
                tracker.onPlaybackPaused(bookA, GOT_TO, speed = 1f, durationMs = BOOK_MS)
                testScope.runCurrent()

                undo.undo()
                testScope.runCurrent()

                place(bookA).positionMs shouldBe PLACE_IN_A
            }
        }
    })

/** What the player has as the listener jumps into B. */
private enum class JumpStart { A_PLAYING, B_PLAYING, B_PAUSED }

/** What can happen between a jump and its Undo. */
private enum class JumpStep {
    JUMP_AGAIN,
    JUMP_INTO_OTHER,
    PLAY_IT,
    PLAY_OTHER,
    PAUSE,
    SETTLE,
    NEWER_PLACE_ARRIVES,
    UNDO_OLDEST,
    UNDO_NEWEST,
}

/** A jump into B from [start], then [one] and [two], then every Undo there is, the newest or the oldest first. */
private data class TapOrder(
    val start: JumpStart,
    val one: JumpStep,
    val two: JumpStep,
    val newestFirst: Boolean,
)

/** Every two steps from [start]. An Undo as the second would only repeat the ones that follow, which vary in order. */
private fun tapOrders(start: JumpStart): List<TapOrder> {
    val seconds = JumpStep.entries - JumpStep.UNDO_OLDEST - JumpStep.UNDO_NEWEST
    return JumpStep.entries.flatMap { one ->
        seconds.map { two -> TapOrder(start, one, two, newestFirst = (one.ordinal + two.ordinal) % 2 == 0) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun JumpRig.tapInOrder(order: TapOrder) {
    savePlace(bookA, PLACE_IN_A)
    savePlace(bookB, PLACE_IN_B)
    if (order.start == JumpStart.A_PLAYING) playing(bookA, PLACE_IN_A) else playing(bookB, PLACE_IN_B)
    if (order.start == JumpStart.B_PAUSED) session.session.playPause()
    testScope.runCurrent()

    val undos = mutableListOf(jump.jump(bookB, JUMPED_TO))
    [order.one, order.two].forEach { take(it, undos) }
    (if (order.newestFirst) undos.reversed() else undos).forEach { undo ->
        undo.undo()
        testScope.runCurrent()
    }

    place(bookA).positionMs shouldBe PLACE_IN_A
    // Listening on here after another device's place arrived is newer than it, so either place may be the one that stands.
    val hasNewerPlace = JumpStep.NEWER_PLACE_ARRIVES in [order.one, order.two]
    place(bookB).positionMs shouldBeIn if (hasNewerPlace) [PLACE_IN_B, PLACE_ON_TABLET] else [PLACE_IN_B]
    savesAgain(bookB)
    savesAgain(bookA)
}

@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun JumpRig.take(
    step: JumpStep,
    undos: MutableList<JumpUndo>,
) {
    when (step) {
        JumpStep.JUMP_AGAIN -> {
            undos += jump.jump(bookB, LATER_JUMP_TO)
        }

        JumpStep.JUMP_INTO_OTHER -> {
            undos += jump.jump(bookA, JUMPED_TO)
        }

        JumpStep.PLAY_IT -> {
            session.session.playBook(bookB, null)
        }

        JumpStep.PLAY_OTHER -> {
            session.session.playBook(bookA, null)
        }

        JumpStep.PAUSE -> {
            if (session.session.wayBack.standing
                    ?.isPlaying == true
            ) {
                session.session.playPause()
            }
        }

        JumpStep.SETTLE -> {
            testScope.runCurrent()
        }

        JumpStep.NEWER_PLACE_ARRIVES -> {
            savePlace(bookB, PLACE_ON_TABLET, lastPlayedAt = NEWEST)
        }

        JumpStep.UNDO_OLDEST -> {
            undos.first().undo()
        }

        JumpStep.UNDO_NEWEST -> {
            undos.last().undo()
        }
    }
}

/** Whether a jump into a book offers Undo, by what the server can do and whether the book was finished. */
private class UndoOffer(
    val server: String,
    val canUndoRelisten: Boolean,
    val isFinished: Boolean,
    val offered: Boolean,
) {
    val book get() = if (isFinished) "a finished book" else "an unfinished book"
    val answer get() = if (offered) "offers Undo" else "offers none"
}
