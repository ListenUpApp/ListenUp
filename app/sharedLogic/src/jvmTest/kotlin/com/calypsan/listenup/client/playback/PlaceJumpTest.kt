package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakePlayer
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val BOOK_MS = 7_200_000L

/** Where the listener is in A when they jump, and the place B keeps. */
private const val PLACE_IN_A = 3_500_000L
private const val PLACE_IN_B = 1_000_000L

/** The place in B the listener picks out of their history, and how far they get before Undo. */
private const val JUMPED_TO = 5_000_000L
private const val GOT_TO = 5_004_000L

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
    })

@OptIn(ExperimentalCoroutinesApi::class)
private fun jumpSpec(block: suspend JumpRig.() -> Unit) =
    runTest {
        val rig = JumpRig(this)
        try {
            [bookA, bookB, bookC].forEach { rig.withBook(it) }
            runCurrent()
            rig.block()
        } finally {
            rig.session.close()
            rig.db.close()
        }
    }

/** The web and desktop wiring, where the manager drives the player itself and saves every pause it reports. */
@OptIn(ExperimentalCoroutinesApi::class)
private class JumpRig(
    val testScope: TestScope,
) {
    val db = createInMemoryTestDatabase(StandardTestDispatcher(testScope.testScheduler))
    val player = FakePlayer()
    private val positions =
        PlaybackPositionRepositoryImpl(
            dao = db.playbackPositionDao(),
            transactionRunner = RoomTransactionRunner(db),
            pendingQueue =
                PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = { AppResult.Success(Unit) }),
            authSession = FakeAuthSession(userId = "u1"),
        )
    lateinit var tracker: ProgressTracker
    lateinit var manager: PlaybackManagerImpl
    val session =
        PlayerSessionRig(
            testScope = testScope,
            playerEngine = { scope ->
                tracker = ProgressTracker(FakeDownloadRepository(), positions, scope, ErrorBus())
                manager = realPlaybackManager(db, tracker, scope, persistTransitionsViaReporter = true)
                ManagedPlayerEngine(
                    playbackManager = manager,
                    playbackController = AudioPlayerController(player, manager),
                    startGate = NoPlaybackStartGate,
                    progressTracker = tracker,
                    outputRoute = NoOutputRoute,
                    scope = scope,
                )
            },
            positionRepository = positions,
        )
    val jump = PlaceJump(session.session, tracker, positions)

    suspend fun withBook(bookId: BookId) {
        seedPlayableBook(db, bookId, bookId.value.replace("book-", "af-"))
        session.withBook(bookId.value, durationMs = BOOK_MS)
    }

    /** [bookId] plays, and has got to [positionMs]. */
    fun playing(
        bookId: BookId,
        positionMs: Long,
    ) {
        session.session.playBook(bookId, null)
        testScope.runCurrent()
        player.advancePosition(positionMs)
        testScope.runCurrent()
    }

    suspend fun savePlace(
        bookId: BookId,
        positionMs: Long,
        finishedAt: Long? = null,
        startedAt: Long = 1_000L,
    ) = db.playbackPositionDao().save(
        PlaybackPositionEntity(
            bookId = bookId,
            positionMs = positionMs,
            playbackSpeed = 1f,
            hasCustomSpeed = false,
            updatedAt = 3_000L,
            syncedAt = 3_000L,
            lastPlayedAt = 3_000L,
            isFinished = finishedAt != null,
            finishedAt = finishedAt,
            startedAt = startedAt,
        ),
    )

    suspend fun place(bookId: BookId): PlaybackPositionEntity = db.playbackPositionDao().getLive(bookId).shouldNotBeNull()
}
