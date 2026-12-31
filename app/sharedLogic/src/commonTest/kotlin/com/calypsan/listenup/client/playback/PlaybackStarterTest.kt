package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.LibraryShowcase
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.test.fake.positionFor
import com.calypsan.listenup.client.voice.testContinueListeningBook
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class) // getCompleted: the answer has to be there already
class PlaybackStarterTest :
    FunSpec({
        test("a book that starts playing answers Success with its id") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    runCurrent()

                    starter.playAndAwait(BookId("b1")) shouldBe playing("b1")
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        test("it answers only once audio moves, not when the command is sent") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    val gate = CompletableDeferred<Unit>()
                    rig.engine.loadSuspension = { gate.await() }
                    runCurrent()

                    val answer = async(start = CoroutineStart.UNDISPATCHED) { starter.playAndAwait(BookId("b1")) }
                    runCurrent()
                    answer.isCompleted shouldBe false

                    gate.complete(Unit)
                    answer.await() shouldBe playing("b1")
                }
            }
        }

        test("a load the engine fails answers that failure") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.UnsupportedFormat())
                    runCurrent()

                    starter.playAndAwait(BookId("b1")) shouldBe AppResult.Failure(PlaybackError.UnsupportedFormat())
                }
            }
        }

        test("a book that never starts playing answers CouldNotStart once the bound passes") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    runCurrent()

                    val result = starter.playAndAwait(BookId("b1"), within = 10.seconds)

                    result.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                    testScheduler.currentTime shouldBe 10_000L
                }
            }
        }

        test("a failure left over from an earlier start is not taken for this start's answer") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.UnsupportedFormat())
                    runCurrent()
                    starter.playAndAwait(BookId("b1"))
                    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.UnsupportedFormat())

                    rig.engine.loadResult = AppResult.Success(EngineLoad(ServerConversion.COVERED))
                    starter.playAndAwait(BookId("b1")) shouldBe playing("b1")
                }
            }
        }

        test("cancelling the caller cancels the wait instead of answering a failure") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.loadSuspension = { CompletableDeferred<Unit>().await() }
                    runCurrent()

                    var answered: AppResult<StartEnding>? = null
                    val caller = launch { answered = starter.playAndAwait(BookId("b1")) }
                    runCurrent()
                    caller.cancel()
                    runCurrent()

                    // Swallowed, the cancellation would come back as an answer and be assigned here.
                    answered shouldBe null
                    caller.isCancelled shouldBe true
                }
            }
        }

        test("a caller cancelled while the load is in flight calls the load off, so nothing plays after it") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    val gate = CompletableDeferred<Unit>()
                    rig.engine.loadSuspension = { gate.await() }
                    runCurrent()

                    val caller = async { starter.playAndAwait(BookId("b1")) }
                    runCurrent()
                    caller.cancel()
                    runCurrent()
                    gate.complete(Unit)
                    runCurrent()

                    rig.engine.phase.value shouldNotBe EnginePhase.PLAYING
                    rig.loaded.phase shouldNotBe PlayerPhase.Playing
                    rig.loaded.phase shouldNotBe PlayerPhase.Preparing
                }
            }
        }

        test("a listener's Play of the same book while the caller waits makes the load theirs, kept past the bound") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    val gate = CompletableDeferred<Unit>()
                    rig.engine.loadSuspension = { gate.await() }
                    runCurrent()

                    val answer =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            starter.playAndAwait(BookId("b1"), within = 10.seconds)
                        }
                    runCurrent()
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    answer
                        .await()
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                    runCurrent()
                    gate.complete(Unit)
                    runCurrent()

                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        test("a listener's own load already in flight when the caller asks is left alone when the caller gives up") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    val gate = CompletableDeferred<Unit>()
                    rig.engine.loadSuspension = { gate.await() }
                    runCurrent()
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    runCurrent()

                    starter
                        .playAndAwait(BookId("b1"), within = 10.seconds)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                    runCurrent()
                    gate.complete(Unit)
                    runCurrent()

                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        test("with no time left to wait, nothing is started and the answer is CouldNotStart at once") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    runCurrent()

                    starter
                        .playAndAwait(BookId("b1"), within = Duration.ZERO)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                    runCurrent()

                    rig.engine.loads.shouldBeEmpty()
                    rig.engine.calls shouldNotContain "beginLoad:b1"
                }
            }
        }

        test("a book this device does not have answers NotFound, and the book playing keeps playing") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("x")
                    runCurrent()
                    starter.playAndAwait(BookId("x"))

                    starter
                        .playAndAwait(BookId("missing"))
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<BookError.NotFound>()
                    rig.loaded shouldBe xPlaying
                    rig.engine.loads.map { it.first } shouldBe [BookId("x")]
                }
            }
        }

        test("a deleted book answers NotFound, and the book playing keeps playing") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("x")
                    rig.withBook("deleted")
                    rig.books.markDeleted("deleted")
                    runCurrent()
                    starter.playAndAwait(BookId("x"))

                    starter
                        .playAndAwait(BookId("deleted"))
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<BookError.NotFound>()
                    rig.loaded shouldBe xPlaying
                    rig.engine.loads.map { it.first } shouldBe [BookId("x")]
                }
            }
        }

        test("a deleted book the player still holds is not refused: downloaded and partway through, it may play on") {
            runTest {
                withRig(storedBookId = "loaded") { rig, starter ->
                    rig.withBook("loaded")
                    rig.downloads.setStatus("loaded", BookDownloadStatus.Completed(bookId = "loaded", totalBytes = 1))
                    rig.positions.setPosition(positionFor("loaded", positionMs = 5_000))
                    rig.books.markDeleted("loaded")
                    runCurrent()

                    starter.playAndAwait(BookId("loaded")) shouldBe playing("loaded")
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        test("a deleted book the player has given up answers NotFound, and is not started again") {
            runTest {
                withRig(storedBookId = "loaded") { rig, starter ->
                    rig.withBook("loaded")
                    rig.books.markDeleted("loaded")
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.NoLongerAvailable())

                    starter
                        .playAndAwait(BookId("loaded"))
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<BookError.NotFound>()
                    rig.engine.loads.shouldBeEmpty()
                }
            }
        }

        test("a book held for review answers HeldForReview, and the book playing keeps playing") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("x")
                    rig.withBook("held")
                    rig.inbox.held.value = setOf(BookId("held"))
                    runCurrent()
                    starter.playAndAwait(BookId("x"))

                    starter
                        .playAndAwait(BookId("held"))
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<BookError.HeldForReview>()
                    rig.loaded shouldBe xPlaying
                    rig.engine.loads.map { it.first } shouldBe [BookId("x")]
                }
            }
        }

        test("with another book playing, a requested book that fails answers that failure, not the other's playing") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("x")
                    rig.withBook("y")
                    runCurrent()
                    starter.playAndAwait(BookId("x"))
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.UnsupportedFormat())

                    starter.playAndAwait(BookId("y")) shouldBe AppResult.Failure(PlaybackError.UnsupportedFormat())
                }
            }
        }

        test("a requested book whose load another book's start supersedes answers at once that it was taken over") {
            waitingForALoad { rig, answer, gate ->
                rig.withBook("x")
                rig.session.playBook(BookId("x"), startAtMs = null)
                runCurrent()

                answer.getCompleted() shouldBe takenOver("y")

                gate.complete(Unit)
                runCurrent()
                rig.loaded.bookId shouldBe BookId("x")
                rig.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        test("a requested book another caller's start replaces was taken over") {
            waitingForALoad { rig, answer, _ ->
                rig.withBook("x")
                rig.session.playBookFor(CallerStart(BookId("x")))
                runCurrent()

                answer.getCompleted() shouldBe takenOver("y")
            }
        }

        test("a requested book replaced by one the player starts itself, as from the car, was taken over") {
            buffering { rig, answer ->
                rig.withBook("x")
                engineStartsItself(rig, "x")

                answer.getCompleted() shouldBe takenOver("y")
            }
        }

        test("a book paused while it loads was taken over, and is answered at once") {
            waitingForALoad { rig, answer, _ ->
                rig.session.pause()
                runCurrent()

                answer.getCompleted() shouldBe takenOver("y")
            }
        }

        test("a book paused while it buffers was taken over, by Pause or by the one play and pause button") {
            for (pause in [PlayerSession::pause, PlayerSession::playPause]) {
                buffering { rig, answer ->
                    pause(rig.session)
                    runCurrent()

                    answer.getCompleted() shouldBe takenOver("y")
                }
            }
        }

        test("a book closed while it loads was taken over") {
            waitingForALoad { rig, answer, _ ->
                rig.session.closeBook()
                runCurrent()

                answer.getCompleted() shouldBe takenOver("y")
            }
        }

        test("the listener's own Play of the book is no takeover: the answer waits, and is that it plays") {
            waitingForALoad { rig, answer, gate ->
                rig.session.playBook(BookId("y"), startAtMs = null)
                rig.session.playBook(BookId("y"), startAtMs = 5_000)
                runCurrent()
                answer.isCompleted shouldBe false

                gate.complete(Unit)
                runCurrent()

                answer.getCompleted() shouldBe playing("y")
            }
        }

        test("a book the listener played as well, then paused, was taken over") {
            waitingForALoad { rig, answer, _ ->
                rig.session.playBook(BookId("y"), startAtMs = null)
                rig.session.pause()
                runCurrent()

                answer.getCompleted() shouldBe takenOver("y")
            }
        }

        test("one caller giving up is no takeover for another who waits for the same book") {
            buffering { rig, first ->
                rig.engine.phaseAfterPlay = EnginePhase.BUFFERING
                val second =
                    async(start = CoroutineStart.UNDISPATCHED) { rig.starter().playAndAwait(BookId("y"), within = 20.seconds) }

                first.await().shouldBeInstanceOf<AppResult.Failure>()
                runCurrent()
                second.isCompleted shouldBe false

                second
                    .await()
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<PlaybackError.CouldNotStart>()
            }
        }

        test("the loaded book, paused, plays on from where it is without a second load") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    runCurrent()
                    starter.playAndAwait(BookId("b1"))
                    rig.session.playPause()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Paused

                    starter.playAndAwait(BookId("b1")) shouldBe playing("b1")
                    rig.engine.loads.size shouldBe 1
                }
            }
        }

        test("a load still in flight when the bound passes is called off, so nothing plays after the answer") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    val gate = CompletableDeferred<Unit>()
                    rig.engine.loadSuspension = { gate.await() }
                    runCurrent()

                    starter
                        .playAndAwait(BookId("b1"), within = 10.seconds)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                    runCurrent()
                    gate.complete(Unit)
                    runCurrent()

                    rig.engine.phase.value shouldNotBe EnginePhase.PLAYING
                    rig.loaded.phase shouldNotBe PlayerPhase.Playing
                    rig.loaded.phase shouldNotBe PlayerPhase.Preparing
                }
            }
        }

        test("a start reported on is never called off: past the bound it is still starting, and plays once ready") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    val ready = CompletableDeferred<Unit>()
                    rig.engine.loadSuspension = { ready.await() }
                    runCurrent()

                    starter.playAndReport(BookId("b1"), within = 10.seconds) shouldBe
                        AppResult.Success(StartProgress.StillStarting(BookId("b1")))
                    ready.complete(Unit)
                    runCurrent()

                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        test("a start reported on that failed is not the listener's to retry: they were told") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.ConnectionLost())
                    runCurrent()
                    starter
                        .playAndReport(BookId("b1"))
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<PlaybackError.ConnectionLost>()

                    rig.session.retryServerFor(BookId("b1"))
                    runCurrent()

                    rig.engine.loads.size shouldBe 1
                }
            }
        }

        test("a start reported on answers playing once it plays, and refuses what playAndAwait refuses") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.withBook("held")
                    rig.inbox.held.value = setOf(BookId("held"))
                    runCurrent()

                    starter.playAndReport(BookId("b1")) shouldBe AppResult.Success(StartProgress.Playing(BookId("b1")))
                    starter
                        .playAndReport(BookId("held"))
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<BookError.HeldForReview>()
                    starter
                        .playAndReport(BookId("missing"))
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<BookError.NotFound>()
                }
            }
        }

        test("audio still buffering towards play when the bound passes is paused, so it does not start late") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    runCurrent()

                    starter
                        .playAndAwait(BookId("b1"), within = 10.seconds)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                    runCurrent()

                    rig.engine.calls shouldContain "pause"
                    rig.engine.phase.value shouldBe EnginePhase.PAUSED
                }
            }
        }

        test("a listener's own start still buffering when the caller asks is not paused when the caller gives up") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    rig.engine.phaseAfterPlay = EnginePhase.BUFFERING
                    runCurrent()
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Buffering

                    starter
                        .playAndAwait(BookId("b1"), within = 10.seconds)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                    runCurrent()

                    rig.engine.calls shouldNotContain "pause"
                    rig.engine.phase.value shouldBe EnginePhase.BUFFERING
                }
            }
        }

        test("a listener who pauses and plays again while the caller waits owns the start, so the caller's give-up leaves it") {
            runTest {
                withRig { rig, starter ->
                    pausedAfterAListen(rig, "b1")
                    rig.engine.phaseAfterPlay = EnginePhase.BUFFERING

                    val answer =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            starter.playAndAwait(BookId("b1"), within = 10.seconds)
                        }
                    runCurrent()
                    rig.session.playPause()
                    runCurrent()
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.calls.clear()

                    answer.await() shouldBe takenOver("b1")
                    runCurrent()

                    rig.engine.calls shouldNotContain "pause"
                    rig.engine.phase.value shouldBe EnginePhase.BUFFERING
                }
            }
        }

        test("one caller giving up never calls off a later caller's start of the same book") {
            runTest {
                withRig { rig, starter ->
                    pausedAfterAListen(rig, "b1")
                    rig.engine.phaseAfterPlay = EnginePhase.BUFFERING

                    val first =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            starter.playAndAwait(BookId("b1"), within = 10.seconds)
                        }
                    runCurrent()
                    rig.session.playPause()
                    runCurrent()
                    val second =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            starter.playAndAwait(BookId("b1"), within = 20.seconds)
                        }
                    runCurrent()
                    rig.engine.calls.clear()

                    first.await() shouldBe takenOver("b1")
                    runCurrent()
                    rig.engine.calls shouldNotContain "pause"
                    rig.engine.phase.value shouldBe EnginePhase.BUFFERING

                    // The second caller's start is still its own to call off.
                    second.await().shouldBeInstanceOf<AppResult.Failure>()
                    runCurrent()
                    rig.engine.phase.value shouldBe EnginePhase.PAUSED
                }
            }
        }

        test("a listener who closes the book voids the caller's start, so the caller's give-up leaves the engine's own restart") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    runCurrent()

                    val answer =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            starter.playAndAwait(BookId("b1"), within = 10.seconds)
                        }
                    runCurrent()
                    rig.session.closeBook()
                    runCurrent()
                    engineStartsItself(rig, "b1")
                    rig.engine.calls.clear()

                    answer.await() shouldBe takenOver("b1")
                    runCurrent()

                    rig.engine.calls shouldNotContain "pause"
                    rig.engine.phase.value shouldBe EnginePhase.BUFFERING
                }
            }
        }

        test("a book the engine let go of and started again itself is the listener's, so the caller's give-up leaves it") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    runCurrent()

                    val answer =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            starter.playAndAwait(BookId("b1"), within = 10.seconds)
                        }
                    runCurrent()
                    // The player's service let the book go, then a headset Play or Media3's resumption started it again.
                    rig.engine.loadedBookId.value = null
                    rig.engine.phase.value = EnginePhase.IDLE
                    runCurrent()
                    rig.loaded.isEngineBound shouldBe false
                    engineStartsItself(rig, "b1")
                    rig.engine.calls.clear()

                    answer.await().shouldBeInstanceOf<AppResult.Failure>()
                    runCurrent()

                    rig.engine.calls shouldNotContain "pause"
                    rig.engine.phase.value shouldBe EnginePhase.BUFFERING
                }
            }
        }

        test("a start the player never connected for leaves nothing that stops the listener's next Play of the book") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("b1")
                    // As Android's controller does when the playback service never connects: the load fails, and the
                    // engine reports the same failure as its own error.
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.CouldNotStart())
                    rig.engine.loadSuspension = { rig.engine.error.value = PlaybackError.CouldNotStart() }
                    runCurrent()
                    starter.playAndAwait(BookId("b1")).shouldBeInstanceOf<AppResult.Failure>()

                    rig.engine.loadResult = AppResult.Success(EngineLoad(ServerConversion.COVERED))
                    rig.engine.loadSuspension = {}
                    rig.session.playBook(BookId("b1"), startAtMs = null)
                    runCurrent()

                    rig.loaded.phase shouldBe PlayerPhase.Playing
                    rig.engine.phase.value shouldBe EnginePhase.PLAYING
                }
            }
        }

        test("the requested book fading out under the sleep timer counts as playing") {
            runTest {
                val fading = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.SleepFading, isEngineBound = true)

                flowOf(fading).startOutcome(BookId("b1"), before = PlayerSessionState.NothingLoaded) shouldBe
                    AppResult.Success(BookId("b1"))
            }
        }

        test("resume plays the loaded book, ahead of Continue Listening") {
            runTest {
                withRig(storedBookId = "loaded") { rig, starter ->
                    rig.withBook("loaded")
                    rig.withBook("recent")
                    rig.home.continueListeningBooks = [testContinueListeningBook(bookId = "recent")]
                    runCurrent()

                    starter.resumeAndAwait() shouldBe playing("loaded")
                    rig.loaded.bookId shouldBe BookId("loaded")
                }
            }
        }

        test("with nothing loaded, resume plays the first Continue Listening book") {
            runTest {
                withRig { rig, starter ->
                    rig.withBook("recent")
                    rig.home.continueListeningBooks = [testContinueListeningBook(bookId = "recent")]
                    runCurrent()

                    starter.resumeAndAwait() shouldBe playing("recent")
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }
        }

        test("with nothing loaded and nothing in progress, resume answers Success with no book and plays nothing") {
            runTest {
                withRig { rig, starter ->
                    runCurrent()

                    starter.resumeAndAwait() shouldBe AppResult.Success(null)
                    rig.engine.loads shouldBe emptyList()
                }
            }
        }

        test("a Continue Listening read that fails is resume's answer") {
            runTest {
                val failing = FailingHomeRepository(TransportError.NetworkUnavailable())
                withRig(home = failing) { _, starter ->
                    runCurrent()

                    starter.resumeAndAwait() shouldBe AppResult.Failure(TransportError.NetworkUnavailable())
                }
            }
        }
    })

private fun playing(id: String) = AppResult.Success(StartEnding.Playing(BookId(id)))

private fun takenOver(id: String) = AppResult.Success(StartEnding.TakenOver(BookId(id)))

private val xPlaying = PlayerSessionState.Loaded(BookId("x"), PlayerPhase.Playing, isEngineBound = true)

/** [id] loaded, played by the listener and paused, so a later Play resumes it without a load. */
private fun TestScope.pausedAfterAListen(
    rig: PlayerSessionRig,
    id: String,
) {
    rig.withBook(id)
    runCurrent()
    rig.session.playBook(BookId(id), startAtMs = null)
    runCurrent()
    rig.session.playPause()
    runCurrent()
    rig.loaded.phase shouldBe PlayerPhase.Paused
}

/** The engine takes [id] up and buffers it on its own, as a headset Play or Media3's playback resumption does. */
private fun TestScope.engineStartsItself(
    rig: PlayerSessionRig,
    id: String,
) {
    rig.engine.loadedBookId.value = BookId(id)
    rig.engine.phase.value = EnginePhase.BUFFERING
    runCurrent()
    rig.loaded.phase shouldBe PlayerPhase.Buffering
}

/** Runs [body] while a caller waits up to 10 s for book "y", whose load ends when the gate is completed. */
private suspend fun waitingForALoad(
    body: suspend TestScope.(PlayerSessionRig, Deferred<AppResult<StartEnding>>, CompletableDeferred<Unit>) -> Unit,
) {
    val gate = CompletableDeferred<Unit>()
    waitingForY(setUp = { it.engine.loadSuspension = { gate.await() } }) { rig, answer -> body(rig, answer, gate) }
}

/** Runs [body] while a caller waits up to 10 s for book "y", which is loaded and buffers. */
private suspend fun buffering(body: suspend TestScope.(PlayerSessionRig, Deferred<AppResult<StartEnding>>) -> Unit) =
    waitingForY(setUp = { it.engine.phaseAfterLoad = EnginePhase.BUFFERING }, body)

private suspend fun waitingForY(
    setUp: (PlayerSessionRig) -> Unit,
    body: suspend TestScope.(PlayerSessionRig, Deferred<AppResult<StartEnding>>) -> Unit,
) = runTest {
    withRig { rig, starter ->
        rig.withBook("y")
        setUp(rig)
        runCurrent()
        val answer =
            async(start = CoroutineStart.UNDISPATCHED) { starter.playAndAwait(BookId("y"), within = 10.seconds) }
        runCurrent()
        answer.isCompleted shouldBe false
        body(rig, answer)
    }
}

/** Runs [body] over a [PlayerSessionRig] and a [PlaybackStarter] on its session, closing the rig after. */
private suspend fun TestScope.withRig(
    storedBookId: String? = null,
    home: HomeRepository? = null,
    body: suspend TestScope.(PlayerSessionRig, PlaybackStarter) -> Unit,
) {
    val rig = PlayerSessionRig(this, storedBookId = storedBookId)
    try {
        body(rig, rig.starter(home ?: rig.home))
    } finally {
        rig.close()
    }
}

/** A [PlaybackStarter] on this rig's session. */
private fun PlayerSessionRig.starter(home: HomeRepository = this.home) =
    PlaybackStarter(
        session = session,
        loadedBooks = loadedBooks,
        homeRepository = home,
        bookRepository = books,
        inboxRepository = inbox,
    )

/** A [HomeRepository] whose Continue Listening read always fails with [error]. */
private class FailingHomeRepository(
    private val error: TransportError,
) : HomeRepository {
    override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> = AppResult.Failure(error)

    override fun observeContinueListening(limit: Int): Flow<List<ContinueListeningItem>> = emptyFlow()

    override fun observeLibraryShowcase(coverLimit: Int): Flow<LibraryShowcase> = emptyFlow()
}
