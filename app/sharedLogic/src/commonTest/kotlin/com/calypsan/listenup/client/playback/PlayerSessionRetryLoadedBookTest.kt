package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.playback.TimelineFileInput
import com.calypsan.listenup.client.test.fake.BusyDatabase
import com.calypsan.listenup.client.test.fake.positionFor
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val book = BookId("b1")
private val serverAnswers = AppResult.Success(EngineLoad(ServerConversion.COVERED))

/** A spec over a session that has "b1" in its library, and holds it from a cold start when [restored]. */
private fun withPlayer(
    restored: Boolean = false,
    spec: suspend TestScope.(PlayerSessionRig) -> Unit,
) = runTest {
    val rig = PlayerSessionRig(this, storedBookId = "b1".takeIf { restored })
    try {
        rig.withBook("b1")
        runCurrent()
        spec(rig)
    } finally {
        rig.close()
    }
}

/** Whether the app knows the server can be reached. */
private fun PlayerSessionRig.serverKnownReachable(reachable: Boolean) {
    availability.stateFlow.value = availability.stateFlow.value.copy(canPlay = reachable)
}

/** Every load fails with [error] until the [successfulLoad]th one asked for. */
private fun PlayerSessionRig.failLoads(
    error: PlaybackError = PlaybackError.ConnectionLost(),
    successfulLoad: Int = Int.MAX_VALUE,
) {
    engine.loadResult = AppResult.Failure(error)
    engine.loadSuspension = { if (engine.loads.size >= successfulLoad) engine.loadResult = serverAnswers }
}

/** The listener's Play, from [startAtMs] when they tapped a chapter, refused: the app knows the server is gone. */
private fun TestScope.refusePlay(
    rig: PlayerSessionRig,
    startAtMs: Long? = null,
) {
    rig.serverKnownReachable(false)
    rig.failLoads()
    runCurrent()
    rig.session.playBook(book, startAtMs)
    runCurrent()
    rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
}

/** The engine's stream dies, and stays dead past the grace. */
private fun TestScope.loseTheStream(rig: PlayerSessionRig) {
    rig.engine.phase.value = EnginePhase.BUFFERING
    rig.engine.error.value = PlaybackError.ConnectionLost()
    runCurrent()
    advanceTimeBy(PLAYBACK_DROP_GRACE)
    runCurrent()
    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.ConnectionLost())
}

/** The page's Retry, with a server that answers: [expectedLoads] more loads, and the server always asked again. */
private fun TestScope.retryFromThePage(
    rig: PlayerSessionRig,
    expectedLoads: Int,
    page: BookId = book,
) {
    val loadsBefore = rig.engine.loads.size
    val probesBefore = rig.reachability.retryCalls
    rig.engine.loadSuspension = {}
    rig.engine.loadResult = serverAnswers
    rig.session.retryServerFor(page)
    runCurrent()
    rig.engine.loads.size shouldBe loadsBefore + expectedLoads
    rig.reachability.retryCalls shouldBe probesBefore + 1
}

private fun TestScope.playedToTheEnd(rig: PlayerSessionRig) {
    rig.session.playBook(book, startAtMs = null)
    runCurrent()
    rig.engine.phase.value = EnginePhase.ENDED
    runCurrent()
    rig.loaded.phase shouldBe PlayerPhase.Finished
}

/** "b1" paused at 50 s on a stream whose signed URLs have lapsed since. */
private fun TestScope.pausedOvernight(rig: PlayerSessionRig) {
    rig.positions.setPosition(positionFor("b1", positionMs = 50_000).copy(lastPlayedAtMs = 1_000))
    rig.engine.preparedPositionMs = 50_000
    rig.session.playBook(book, startAtMs = null)
    runCurrent()
    rig.engine.timeline.value =
        PlaybackTimeline.build(
            bookId = book,
            files =
                [
                    TimelineFileInput(
                        audioFileId = "af-1",
                        filename = "b1.m4b",
                        format = "m4b",
                        durationMs = 300_000,
                        size = 1_000,
                        localPath = null,
                        streamingUrl = "https://server/api/v1/audio/b1/af-1?exp=1",
                    ),
                ],
            urlsExpireAtMs = 1_000_000,
        )
    rig.session.playPause()
    rig.nowMs = 2_000_000
    runCurrent()
}

/**
 * Book Detail's Retry ([PlayerSession.retryServerFor]). It always asks the server again, and plays the page's book only
 * to answer a Play the listener asked for and never got ([ListenerAsk]). Anything else that merely reads "Can't reach
 * your server" stays silent: Retry on a page never starts audio nobody asked for.
 */
class PlayerSessionRetryLoadedBookTest :
    FunSpec({
        context("a Play the listener asked for went unanswered: Retry plays it") {
            test("refused for lack of a server") {
                withPlayer { rig ->
                    refusePlay(rig)
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.Resume)
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("a chapter tap, refused: from that chapter") {
                withPlayer { rig ->
                    refusePlay(rig, startAtMs = 150_000)
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(150_000))
                }
            }

            test("a chapter tap that failed before the outage was known: from that chapter") {
                withPlayer { rig ->
                    rig.failLoads()
                    rig.session.playBook(book, startAtMs = 150_000)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.ConnectionLost())
                    rig.serverKnownReachable(false)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(150_000))
                }
            }

            test("a load that failed though the server came back while it was still preparing") {
                withPlayer { rig ->
                    val answer = CompletableDeferred<Unit>()
                    rig.serverKnownReachable(false)
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.ConnectionLost())
                    rig.engine.loadSuspension = { answer.await() }
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.serverKnownReachable(true)
                    runCurrent()
                    answer.complete(Unit)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                }
            }

            test("a chapter tap, then a plain Play while it was still preparing: from that chapter") {
                withPlayer { rig ->
                    val answer = CompletableDeferred<Unit>()
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.ConnectionLost())
                    rig.engine.loadSuspension = { answer.await() }
                    rig.session.playBook(book, startAtMs = 150_000)
                    runCurrent()
                    rig.session.playBook(book, startAtMs = null)
                    answer.complete(Unit)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(150_000))
                }
            }

            test("a place picked while it was still preparing: from there") {
                withPlayer { rig ->
                    val answer = CompletableDeferred<Unit>()
                    rig.serverKnownReachable(false)
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.ConnectionLost())
                    rig.engine.loadSuspension = { answer.await() }
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.session.seekTo(150_000)
                    answer.complete(Unit)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(150_000))
                }
            }

            test("failed for a reason the network can't cure, before the server went: it is still asked again") {
                withPlayer { rig ->
                    rig.failLoads(PlaybackError.CouldNotStart())
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.serverKnownReachable(false)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("a load that threw") {
                withPlayer { rig ->
                    rig.engine.loadSuspension = { error("hls.js did not load") }
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                }
            }

            test("a stream that died before any audio") {
                withPlayer { rig ->
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    rig.session.playBook(book, startAtMs = 150_000)
                    runCurrent()
                    rig.engine.error.value = PlaybackError.ConnectionLost()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.ConnectionLost())
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(150_000))
                }
            }

            test("halted mid-listen by a drop that outlasted its grace: on from the saved place") {
                withPlayer { rig ->
                    rig.session.playBook(book, startAtMs = 150_000)
                    runCurrent()
                    loseTheStream(rig)
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.GoOn)
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("the bar's Play of a restored book, from the place they had moved it to") {
                withPlayer(restored = true) { rig ->
                    rig.session.seekTo(150_000)
                    rig.failLoads()
                    rig.session.playPause()
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(150_000))
                }
            }

            test("the bar's Play of a paused book whose stream had lapsed") {
                withPlayer { rig ->
                    pausedOvernight(rig)
                    rig.failLoads()
                    rig.session.playPause()
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                }
            }

            listOf<Triple<String, (PlayerSession) -> Unit, PlaybackStart>>(
                Triple("Play", { it.playPause() }, PlaybackStart.Resume),
                Triple("a seek, which plays it", { it.seekTo(100_000) }, PlaybackStart.At(100_000)),
            ).forEach { [name, command, start] ->
                test("a finished book's $name") {
                    withPlayer { rig ->
                        playedToTheEnd(rig)
                        rig.failLoads()
                        command(rig.session)
                        runCurrent()
                        retryFromThePage(rig, expectedLoads = 1)
                        rig.engine.loads.last() shouldBe (book to start)
                    }
                }
            }

            test("halted mid-listen, though the server came back and dropped again since: its error still stood") {
                withPlayer { rig ->
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    loseTheStream(rig)
                    listOf(false, true, false).forEach { reachable ->
                        rig.serverKnownReachable(reachable)
                        runCurrent()
                    }
                    retryFromThePage(rig, expectedLoads = 1)
                }
            }

            test("an assistant's start that played, then halted mid-listen: the listener was listening") {
                withPlayer { rig ->
                    rig.session.playBookFor(CallerStart(book))
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                    loseTheStream(rig)
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("an assistant's start the listener's own Play made theirs") {
                withPlayer { rig ->
                    val answer = CompletableDeferred<Unit>()
                    rig.serverKnownReachable(false)
                    rig.engine.loadResult = AppResult.Failure(PlaybackError.ConnectionLost())
                    rig.engine.loadSuspension = { answer.await() }
                    rig.session.playBookFor(CallerStart(book))
                    runCurrent()
                    rig.session.playBook(book, startAtMs = null)
                    answer.complete(Unit)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 1)
                }
            }
        }

        context("nothing the listener asked for went unanswered: Retry only asks the server again") {
            test("a cold-start restore nobody played") {
                withPlayer(restored = true) { rig ->
                    rig.serverKnownReachable(false)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a restore of a book that isn't downloaded, with the device offline") {
                withPlayer(restored = true) { rig ->
                    rig.network.onlineFlow.value = false
                    rig.serverKnownReachable(false)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.OfflineNotDownloaded())
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a Play that played, then was paused, with the server then out of reach") {
                withPlayer { rig ->
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.session.playPause()
                    runCurrent()
                    rig.serverKnownReachable(false)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 0)
                    rig.loaded.phase shouldBe PlayerPhase.Paused
                }
            }

            test("a book that played to its end, whose stream then died") {
                withPlayer { rig ->
                    playedToTheEnd(rig)
                    rig.engine.error.value = PlaybackError.ConnectionLost()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.ConnectionLost())
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a paused book whose stream then died") {
                withPlayer { rig ->
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.error.value = PlaybackError.ConnectionLost()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.ConnectionLost())
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a Play paused from the bar before any audio, whose stream then died") {
                withPlayer { rig ->
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.session.playPause()
                    rig.engine.error.value = PlaybackError.ConnectionLost()
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a Play paused from a headset before any audio, whose stream then died") {
                withPlayer { rig ->
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.engine.phase.value = EnginePhase.PAUSED
                    runCurrent()
                    rig.engine.error.value = PlaybackError.ConnectionLost()
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a failed Play the listener dismissed") {
                withPlayer { rig ->
                    rig.failLoads()
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.session.dismissError()
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a refused Play the listener dismissed") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.session.dismissError()
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a halted listen the listener dismissed") {
                withPlayer { rig ->
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    loseTheStream(rig)
                    rig.session.dismissError()
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a refused Play of a book the listener then moved: the bar's Play is how it starts there") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.session.seekTo(150_000)
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a refused Play of a book the listener then skipped through") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.session.skipForward()
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a refused Play whose book could be reached again since, when the server drops once more") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.serverKnownReachable(false)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("such a Play made while a Retry they had called off was still waiting for the server") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.session.dismissError()
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.serverKnownReachable(false)
                    runCurrent()
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a refused Play of a book closed since, then loaded again without a Play") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.session.closeBook()
                    runCurrent()
                    rig.loadedBooks.setLoaded(book)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            test("a refused Play of another book than the page's") {
                withPlayer { rig ->
                    refusePlay(rig)
                    retryFromThePage(rig, expectedLoads = 0, page = BookId("b2"))
                }
            }

            test("a Play refused because the book is held for review, with the server then out of reach") {
                withPlayer { rig ->
                    rig.inbox.hold("b1")
                    rig.failLoads()
                    runCurrent()
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Unavailable(BookError.HeldForReview())
                    retryFromThePage(rig, expectedLoads = 0)
                    rig.inbox.held.value = []
                    rig.serverKnownReachable(false)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
                    retryFromThePage(rig, expectedLoads = 0)
                }
            }

            listOf(true, false).forEach { outageKnown ->
                test("an assistant's start that ${if (outageKnown) "was refused" else "failed"}: it was told so") {
                    withPlayer { rig ->
                        rig.serverKnownReachable(!outageKnown)
                        rig.failLoads()
                        runCurrent()
                        rig.session.playBookFor(CallerStart(book))
                        runCurrent()
                        retryFromThePage(rig, expectedLoads = 0)
                    }
                }

                test("an assistant's start ${if (outageKnown) "refused" else "failed"} after the listener's own was") {
                    withPlayer { rig ->
                        refusePlay(rig)
                        rig.serverKnownReachable(!outageKnown)
                        rig.session.playBookFor(CallerStart(book))
                        runCurrent()
                        retryFromThePage(rig, expectedLoads = 0)
                    }
                }
            }
        }

        context("the Retry itself") {
            test("starts the load inside the tap, while a browser still counts it as one") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.engine.calls.clear()
                    rig.session.retryServerFor(book)
                    rig.engine.calls shouldContain "beginLoad:b1"
                }
            }

            test("that loads before its probe heals the connection loads once more, then plays") {
                withPlayer { rig ->
                    refusePlay(rig, startAtMs = 150_000)
                    rig.failLoads(successfulLoad = 3)
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.engine.loads.size shouldBe 2
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.loads.size shouldBe 3
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(150_000))
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("whose probe finds the server at another address loads once more, with no outage ever known") {
                withPlayer { rig ->
                    val found = CompletableDeferred<Unit>()
                    rig.reachability.retrySuspension = { found.await() }
                    rig.failLoads(successfulLoad = 3)
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.engine.loads.size shouldBe 2

                    found.complete(Unit)
                    runCurrent()
                    rig.engine.loads.size shouldBe 3
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("never loads a third time, however often the connection heals") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.session.retryServerFor(book)
                    runCurrent()
                    repeat(3) {
                        rig.serverKnownReachable(true)
                        runCurrent()
                        rig.serverKnownReachable(false)
                        runCurrent()
                    }
                    rig.engine.loads.size shouldBe 3
                }
            }

            test("does not load a book again that the network can't help") {
                withPlayer { rig ->
                    rig.failLoads(PlaybackError.CouldNotStart())
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.engine.loads.size shouldBe 2
                }
            }

            test("is over in time though a busy database holds up why the book can't play") {
                withPlayer { rig ->
                    val database = BusyDatabase()
                    refusePlay(rig)
                    rig.reachability.retrySuspension = { rig.inbox.heldSource = database.observe() }
                    rig.session.retryServerFor(book)
                    runCurrent()
                    advanceTimeBy(RETRY_HEAL_BOUND + 1.seconds)
                    database.heardTimeout shouldBe false
                    rig.engine.loads.size shouldBe 2
                }
            }

            test("is long over when the server comes back minutes later: nothing starts by itself") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.session.retryServerFor(book)
                    runCurrent()
                    advanceTimeBy(5.minutes)
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.loads.size shouldBe 2
                }
            }

            listOf<Pair<String, (PlayerSession) -> Unit>>(
                "a dismiss" to { it.dismissError() },
                "Close, which sign-out does too" to { it.closeBook() },
                "another book's Play" to { it.playBook(BookId("b2"), startAtMs = null) },
                "a seek" to { it.seekTo(150_000) },
                "a skip" to { it.skipForward() },
                "a chapter move" to { it.nextChapter() },
            ).forEach { [takesItBack, command] ->
                test("is called off by $takesItBack before the server is back: nothing more loads") {
                    withPlayer { rig ->
                        rig.withBook("b2")
                        refusePlay(rig)
                        rig.session.retryServerFor(book)
                        runCurrent()
                        command(rig.session)
                        runCurrent()
                        rig.engine.loadResult = serverAnswers
                        rig.serverKnownReachable(true)
                        runCurrent()
                        rig.engine.loads.count { it.first == book } shouldBe 2
                    }
                }
            }

            test("is called off when another book became the loaded one meanwhile") {
                withPlayer { rig ->
                    rig.withBook("b2")
                    refusePlay(rig)
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.loadedBooks.rememberLoaded(BookId("b2"))
                    runCurrent()
                    rig.loaded.bookId shouldBe BookId("b2")
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.loads.size shouldBe 2
                    rig.loaded.bookId shouldBe BookId("b2")
                }
            }

            test("is called off by a pause before any audio: the stream dying after it loads nothing more") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.engine.loadSuspension = {}
                    rig.engine.loadResult = serverAnswers
                    rig.engine.phaseAfterLoad = EnginePhase.BUFFERING
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.session.playPause()
                    rig.engine.error.value = PlaybackError.ConnectionLost()
                    runCurrent()
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.loads.size shouldBe 2
                }
            }

            test("the browser refuses its second load for want of a tap: it says so, stops, and one tap plays") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.failLoads(successfulLoad = 3)
                    rig.engine.phaseAfterLoad = EnginePhase.PAUSED
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.error.value = PlaybackError.AutoplayBlocked()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Failed(PlaybackError.AutoplayBlocked())
                    rig.serverKnownReachable(false)
                    runCurrent()
                    rig.serverKnownReachable(true)
                    advanceTimeBy(1.minutes)
                    rig.engine.loads.size shouldBe 3

                    rig.session.playPause()
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                    rig.engine.loads.size shouldBe 3
                }
            }

            test("tapped twice in one tick starts one load and asks the server twice") {
                withPlayer { rig ->
                    rig.failLoads()
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.engine.loadResult = serverAnswers
                    val answer = CompletableDeferred<Unit>()
                    rig.engine.loadSuspension = { answer.await() }
                    rig.session.retryServerFor(book)
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.engine.loads.size shouldBe 2
                    rig.reachability.retryCalls shouldBe 2
                }
            }

            test("tapped again while its probe is still out loads now, and once more at most when the server answers") {
                withPlayer { rig ->
                    refusePlay(rig)
                    rig.session.retryServerFor(book)
                    runCurrent()
                    advanceTimeBy(1.seconds)
                    rig.session.retryServerFor(book)
                    runCurrent()
                    rig.engine.loads.size shouldBe 3
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.loads.size shouldBe 4
                }
            }
        }

        context("a plain Play never starts where an unanswered one would have") {
            test("lapsed stream, refused Play, then a newer place from another device: Play resumes from the newer one") {
                withPlayer { rig ->
                    pausedOvernight(rig)
                    refusePlay(rig)
                    rig.positions.setPosition(positionFor("b1", positionMs = 250_000).copy(lastPlayedAtMs = 2_000))
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.Resume)
                }
            }

            test("lapsed stream, refused Play: the page's Retry resumes from the reconciled place too") {
                withPlayer { rig ->
                    pausedOvernight(rig)
                    refusePlay(rig)
                    retryFromThePage(rig, expectedLoads = 1)
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.Resume)
                }
            }

            test("a refused chapter tap, dismissed") {
                withPlayer { rig ->
                    refusePlay(rig, startAtMs = 150_000)
                    rig.session.dismissError()
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.Resume)
                }
            }

            test("a refused chapter tap, after the server came back") {
                withPlayer { rig ->
                    refusePlay(rig, startAtMs = 150_000)
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.Resume)
                }
            }
        }

        context("a listen a failure broke off, then a Retry that failed too, dismissed") {
            fun TestScope.retryFailsAndIsDismissed(
                rig: PlayerSessionRig,
                isFinished: Boolean = false,
                savedAtMs: Long = 150_000,
            ) {
                rig.session.playBook(book, startAtMs = 150_000)
                runCurrent()
                // A finished book played again keeps its finish when the listener marks it finished as it plays.
                rig.positions.setPosition(positionFor("b1", positionMs = savedAtMs, isFinished = isFinished))
                loseTheStream(rig)
                rig.failLoads()
                rig.session.retry()
                runCurrent()
                rig.session.dismissError()
                runCurrent()
                rig.loaded.phase shouldBe if (isFinished) PlayerPhase.Finished else PlayerPhase.Restored
                rig.engine.loadResult = serverAnswers
            }

            test("the bar's Play goes on with it") {
                withPlayer { rig ->
                    retryFailsAndIsDismissed(rig)
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.GoOn)
                }
            }

            test("the bar's Play goes on with it when the book is finished, not over from the start") {
                withPlayer { rig ->
                    retryFailsAndIsDismissed(rig, isFinished = true)
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.GoOn)
                }
            }

            test("the bar's Retry goes on with a finished book that can't be reached yet") {
                withPlayer { rig ->
                    retryFailsAndIsDismissed(rig, isFinished = true)
                    rig.serverKnownReachable(false)
                    runCurrent()
                    rig.loaded.phase shouldBe PlayerPhase.Unavailable(PlaybackError.ServerUnreachable())
                    rig.session.retry()
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.GoOn)
                }
            }

            test("the bar's Play starts a book over that the failure finished: nothing is left to hear") {
                withPlayer { rig ->
                    retryFailsAndIsDismissed(rig, isFinished = true, savedAtMs = 300_000)
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.Resume)
                }
            }

            test("the bar's Play starts where the listener moved it since, still the same listen") {
                withPlayer { rig ->
                    retryFailsAndIsDismissed(rig)
                    rig.session.seekTo(100_000)
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(100_000, isGoingOn = true))
                }
            }

            test("a chapter tap is a new listen, from its tap on") {
                withPlayer { rig ->
                    retryFailsAndIsDismissed(rig)
                    rig.failLoads()
                    rig.session.playBook(book, startAtMs = 200_000)
                    runCurrent()
                    rig.session.brokenOffBookId shouldBe null
                }
            }

            test("closing the book ends it: loaded again, its Play is a new listen") {
                withPlayer { rig ->
                    retryFailsAndIsDismissed(rig)
                    rig.session.closeBook()
                    runCurrent()
                    rig.session.brokenOffBookId shouldBe null
                    rig.loadedBooks.setLoaded(book)
                    runCurrent()
                    rig.session.playPause()
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.Resume)
                }
            }
        }

        context("the bar's Retry is the same Retry") {
            test("it starts a refused chapter tap from that chapter, and loads once more when its probe heals") {
                withPlayer { rig ->
                    refusePlay(rig, startAtMs = 150_000)
                    rig.failLoads(successfulLoad = 3)
                    rig.session.retry()
                    runCurrent()
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.loads.drop(1) shouldBe
                        [book to PlaybackStart.At(150_000), book to PlaybackStart.At(150_000)]
                    rig.loaded.phase shouldBe PlayerPhase.Playing
                }
            }

            test("its second load reads the saved place again: another device may have listened on meanwhile") {
                withPlayer { rig ->
                    rig.session.playBook(book, startAtMs = 150_000)
                    runCurrent()
                    loseTheStream(rig)
                    rig.serverKnownReachable(false)
                    rig.failLoads(successfulLoad = 3)
                    rig.session.retry()
                    runCurrent()
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.loads.drop(1) shouldBe [book to PlaybackStart.At(150_000, isGoingOn = true), book to PlaybackStart.GoOn]
                }
            }

            test("its second load keeps a place the listener picked while the book was failed") {
                withPlayer { rig ->
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    loseTheStream(rig)
                    rig.session.seekTo(100_000)
                    rig.serverKnownReachable(false)
                    rig.failLoads(successfulLoad = 3)
                    rig.session.retry()
                    runCurrent()
                    rig.serverKnownReachable(true)
                    runCurrent()
                    rig.engine.loads.drop(1) shouldBe
                        List(2) { book to PlaybackStart.At(100_000, isGoingOn = true) }
                }
            }

            test("it starts a failed chapter tap from that chapter, though the server came back since") {
                withPlayer { rig ->
                    rig.failLoads()
                    rig.session.playBook(book, startAtMs = 150_000)
                    runCurrent()
                    listOf(false, true).forEach { reachable ->
                        rig.serverKnownReachable(reachable)
                        runCurrent()
                    }
                    rig.session.retry()
                    runCurrent()
                    rig.engine.loads.last() shouldBe (book to PlaybackStart.At(150_000))
                }
            }

            test("tapped twice in one tick it starts one load") {
                withPlayer { rig ->
                    rig.failLoads()
                    rig.session.playBook(book, startAtMs = null)
                    runCurrent()
                    rig.engine.loadSuspension = { CompletableDeferred<Unit>().await() }
                    rig.session.retry()
                    rig.session.retry()
                    runCurrent()
                    rig.engine.loads.size shouldBe 2
                }
            }
        }
    })
