import Testing
@testable import ListenUp

/// Critical-path coverage for the audiobook promise "never lose the user's place"
/// (iOS charter rule 13) and the engine's failure states.
///
/// `PlayerCoordinatorTests` covers save-when-loaded, save-no-op-when-idle and seek-reports-position,
/// and `ScenePhasePolicyTests` covers the background-save decision. This file fills the remaining
/// gaps: pause carries the reached position, the finish truth, and the typed failure reports.

@Suite("Pause persistence")
struct PausePersistenceTests {
    /// Pausing reports the user's current place. Pause is one of the three save triggers and must
    /// carry the position that was reached.
    @Test func pauseReportsCurrentPosition() async throws {
        let harness = PlayerHarness()
        await harness.loadAndStart()

        // `rate: 0` (paused sample) holds the position exactly; a positive rate would start
        // the display link and interpolate past 12345.
        harness.engine.emit(.position(ms: 12345, rate: 0.0))
        await awaitObservation { harness.coordinator.bookPositionMs == 12345 }

        await harness.run(.pause)
        await harness.engine.waitUntilPaused()

        await awaitUntil { harness.progress.pausedCalls.contains { $0.0 == "book1" && $0.1 == 12345 } }
        #expect(
            harness.progress.pausedCalls.contains { $0.0 == "book1" && $0.1 == 12345 },
            "expected a pause report at 12345 for book1; recorded: \(harness.progress.pausedCalls)"
        )
    }
}

@Suite("Finish truth")
struct FinishTruthTests {
    /// End-of-media reports where the listener actually was, not the book's duration, and tells the
    /// shared player the engine ended.
    @Test func bookEndedReportsTheRealPosition() async throws {
        let harness = PlayerHarness()
        await harness.loadAndStart()
        harness.engine.emit(.position(ms: 24000, rate: 0.0))
        await awaitObservation { harness.coordinator.bookPositionMs == 24000 }

        harness.engine.emit(.ended)

        await awaitUntil { !harness.progress.finished.isEmpty }
        #expect(harness.progress.finished.first?.positionMs == 24000)
        #expect(harness.progress.finished.first?.durationMs == 60000)
        await awaitObservation { harness.coordinator.enginePhase == .ended }
        #expect(harness.facts.phases.last == .ended)
    }

    /// A pause carries the book's duration, so the shared tracker can tell a pause in the end
    /// credits (the book is finished) from any other pause.
    @Test func pauseCarriesTheBookDuration() async throws {
        let harness = PlayerHarness()
        await harness.loadAndStart()
        harness.engine.emit(.position(ms: 59800, rate: 0.0))
        await awaitObservation { harness.coordinator.bookPositionMs == 59800 }

        await harness.run(.pause)

        await awaitUntil { !harness.progress.pausedDurations.isEmpty }
        #expect(harness.progress.pausedDurations.last == 60000)
    }
}

@Suite("Buffering promotion")
struct BufferingPromotionTests {
    /// Audio actually advancing promotes a `.buffering` phase to `.playing`. The engine's `.ready` is a
    /// KVO *transition*; if it lands inside the loading gate it is dropped and nothing re-emits it.
    /// Position samples carry the player's real rate, and a positive rate IS "audio is advancing".
    @Test func advancingAudioPromotesBufferingToPlaying() async throws {
        let harness = PlayerHarness()
        await harness.engine.setAutoReadyOnPlay(false)
        await harness.loadAndStart()
        #expect(!harness.coordinator.isPlaying, "fresh load with no engine events should still be buffering")

        harness.engine.emit(.position(ms: 250, rate: 1.0))

        await awaitObservation { harness.coordinator.isPlaying }
        #expect(harness.coordinator.isPlaying, "advancing audio (rate > 0) must promote buffering to playing")
    }

    /// A paused-rate position sample must NOT promote — rate 0 samples arrive while genuinely buffering.
    @Test func stalledAudioDoesNotPromoteBuffering() async throws {
        let harness = PlayerHarness()
        await harness.engine.setAutoReadyOnPlay(false)
        await harness.loadAndStart()

        harness.engine.emit(.position(ms: 250, rate: 0.0))
        await awaitObservation { harness.coordinator.bookPositionMs == 250 }

        #expect(!harness.coordinator.isPlaying, "a rate-0 sample is not evidence of playback")
    }
}

@Suite("Engine failures")
struct EngineFailureTests {
    /// A prepared book whose timeline yields no playable segments is reported as could-not-start.
    @Test func emptyTimelineReportsCouldNotStart() async {
        let harness = PlayerHarness()
        await harness.run(.load(bookId: "book1", prepared: .fixture(localPath: nil, streamingUrl: "")))

        #expect(harness.facts.failures == [.couldNotStart(detail: "no audio")])
        #expect(harness.coordinator.engineBook == nil)
    }

    /// An engine load failure is reported typed and holds nothing, so nothing saves against it.
    @Test func loadFailureReportsCouldNotStart() async {
        let harness = PlayerHarness()
        await harness.engine.setLoadShouldFail(true)
        await harness.run(.load(bookId: "book1", prepared: .fixture()))

        await awaitObservation { harness.coordinator.engineBook == nil }
        #expect(harness.facts.failures == [.couldNotStart(detail: "engine load failed")])
        await harness.coordinator.saveCurrentPosition()
        #expect(harness.progress.savedNow.isEmpty)
    }

    /// An item failure mid-play reaches the shared player with its typed cause.
    @Test func itemFailureIsReportedTyped() async {
        let harness = PlayerHarness()
        await harness.loadAndStart()

        harness.engine.emit(.failed(.connectionLost(detail: "NSURLErrorDomain -1005")))

        await awaitObservation { harness.coordinator.engineBook == nil }
        #expect(harness.facts.failures == [.connectionLost(detail: "NSURLErrorDomain -1005")])
    }

    /// Nothing plays behind an error (6c): a failed item stops the player, so AVPlayer cannot resume the stalled
    /// queue, or move on to the next segment, by itself once the server is back. Only a fresh prepare plays again.
    @Test func failureMidPlayStopsThePlayer() async {
        let harness = PlayerHarness()
        await harness.loadAndStart()
        let pausesBefore = await harness.engine.commandLog.filter { $0 == "pause" }.count

        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await awaitObservation { harness.coordinator.engineBook == nil }

        await awaitUntil(timeout: .seconds(5)) {
            await harness.engine.commandLog.filter { $0 == "pause" }.count > pausesBefore
        }
        #expect(await harness.engine.commandLog.filter { $0 == "pause" }.count == pausesBefore + 1)
    }

    /// Position is sacred: a failure mid-play records the pause and saves the exact place before the book is
    /// dropped, so a Retry (which resumes from the saved place) starts where the audio stopped, not up to 5 s back.
    @Test func failureMidPlayRecordsThePlaceBeforeDroppingTheBook() async {
        let harness = PlayerHarness()
        // Start 3 s short of the place, so reaching it stays inside one 5 s position tick: only the failure path
        // can record 15000 (from 0, the jump alone would cross the tick and save it, whatever the order).
        await harness.loadAndStart("book1", .fixture(resumePositionMs: 12000))
        // `rate: 0` holds the playhead exactly at 15000; a positive rate would interpolate past it.
        harness.engine.emit(.position(ms: 15000, rate: 0.0))
        await awaitObservation { harness.coordinator.bookPositionMs == 15000 }
        #expect(harness.progress.positionUpdates.isEmpty, "the 5 s tick has not saved this place")

        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await awaitObservation { harness.coordinator.engineBook == nil }

        #expect(harness.progress.pausedCalls.last?.0 == "book1")
        #expect(harness.progress.pausedCalls.last?.1 == 15000)
        await awaitUntil { harness.progress.savedNow.contains { $0 == ("book1", 15000) } }
        #expect(harness.progress.savedNow.contains { $0 == ("book1", 15000) })
    }

    /// A failure is no stop of the listener's, so in the end credits it finishes nothing: both reports leave out the
    /// book's length, without which the shared tracker finishes no book. Retry goes on from there.
    @Test func failureInTheEndCreditsDoesNotFinishTheBook() async {
        let harness = PlayerHarness()
        await harness.loadAndStart("book1", .fixture(resumePositionMs: 59_800))

        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await harness.progress.waitForSaveNow(bookId: "book1")

        #expect(harness.progress.pausedCalls.last?.1 == 59_800)
        #expect(harness.progress.pausedDurations.last == 0)
        #expect(harness.progress.savedNowDurations == [0])
        #expect(harness.progress.finished.isEmpty)
    }

    /// A load that gave up (a resume seek that never landed returns `false`) leaves nothing loading: a Play is not
    /// parked behind it as "play when loaded", and the fresh load the shared player sends for that Play reaches the
    /// engine, at the same place, and starts.
    @Test func playAfterAFailedLoadIsServedByAFreshLoad() async {
        let harness = PlayerHarness()
        await harness.engine.setLoadShouldFail(true)
        await harness.run(.load(bookId: "book1", prepared: .fixture(resumePositionMs: 9000), generation: 0))
        await awaitObservation { harness.coordinator.engineBook == nil }
        #expect(harness.facts.failures == [.couldNotStart(detail: "engine load failed")])

        await harness.run(.play)
        #expect(await harness.engine.playCount == 0)

        await harness.engine.setLoadShouldFail(false)
        await harness.loadAndStart("book1", .fixture(resumePositionMs: 9000), generation: 1)
        #expect(await harness.engine.lastLoadStartMs == 9000)
        #expect(await harness.engine.playCount == 1)
    }

    /// A book that never started (its engine load failed) has no place of its own to save.
    @Test func loadFailureRecordsNoPause() async {
        let harness = PlayerHarness()
        await harness.engine.setLoadShouldFail(true)
        await harness.run(.load(bookId: "book1", prepared: .fixture(resumePositionMs: 9000)))
        await awaitObservation { harness.coordinator.engineBook == nil }
        await awaitUntil(timeout: .milliseconds(300)) { !harness.progress.savedNow.isEmpty }
        #expect(harness.progress.pausedCalls.isEmpty)
        #expect(harness.progress.savedNow.isEmpty)
    }

    /// A failed switch (6c): A plays, then B's engine load fails before B ever sounds. A's place is recorded under
    /// A; B gets no position of any kind, so nothing syncs as though it had been started.
    @Test func failedSwitchRecordsNothingForTheBookThatNeverPlayed() async {
        let harness = PlayerHarness()
        await harness.loadAndStart("bookA", .fixture(resumePositionMs: 12000))
        harness.engine.emit(.position(ms: 15000, rate: 0.0))
        await awaitObservation { harness.coordinator.bookPositionMs == 15000 }

        await harness.engine.setLoadShouldFail(true)
        await harness.run(.load(bookId: "bookB", prepared: .fixture()))
        await awaitObservation { harness.coordinator.engineBook == nil }
        await awaitUntil(timeout: .milliseconds(300)) { harness.progress.savedNow.contains { $0.0 == "bookB" } }

        #expect(harness.progress.pausedCalls.contains { $0.0 == "bookA" && $0.1 == 15000 })
        #expect(!harness.progress.startedCalls.contains { $0.0 == "bookB" })
        #expect(!harness.progress.pausedCalls.contains { $0.0 == "bookB" })
        #expect(!harness.progress.positionUpdates.contains { $0.0 == "bookB" })
        #expect(!harness.progress.savedNow.contains { $0.0 == "bookB" })
    }

    /// A play after a failure must not replay the preparation that just failed (its URLs, local paths and token
    /// may be what broke): the coordinator holds nothing, and the shared player prepares the book afresh.
    @Test func playAfterAFailureDoesNotReplayTheFailedPreparation() async {
        let harness = PlayerHarness()
        await harness.loadAndStart()
        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await awaitObservation { harness.coordinator.engineBook == nil }

        await harness.run(.seek(toMs: 20000))
        await harness.run(.play)

        let log = await harness.engine.commandLog
        #expect(log.filter { $0 == "load" }.count == 1)
        #expect(!log.contains("seek"))
        #expect(harness.coordinator.engineBook == nil)
    }

    /// Never stranded from the lock screen, CarPlay or AirPods: a play there after a failure asks the shared
    /// player to play, which prepares the book afresh, tagged with the failed load's generation.
    @Test func remotePlayAfterAFailureAsksTheSharedPlayer() async {
        let harness = PlayerHarness()
        await harness.loadAndStart("book1", .fixture(), generation: 4)
        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await awaitObservation { harness.coordinator.engineBook == nil }

        let volumeCount = await harness.engine.volumeCount
        harness.coordinator.remotePlay()
        harness.coordinator.remoteTogglePlayPause()
        // Remote commands are queued steps; a later instruction reaching the engine means they have run.
        harness.instructions.send(.setVolume(1))
        await harness.engine.waitForVolumeCount(volumeCount + 1)

        #expect(harness.facts.playRequests == [4, 4])
        #expect(await harness.engine.commandLog.filter { $0 == "load" }.count == 1)
    }

    /// The end leaves the player nothing to play, so a play there can't go to the engine: it would show as playing in
    /// silence.
    @Test(arguments: [RemoteAction.play, .togglePlayPause])
    func remotePlayAfterTheEndAsksTheSharedPlayer(command: RemoteAction) async {
        let harness = PlayerHarness()
        await harness.loadAndStart("book1", .fixture(), generation: 4)
        harness.engine.emit(.ended)
        await awaitObservation { harness.coordinator.enginePhase == .ended }

        await harness.coordinator.perform(command)

        #expect(harness.facts.playRequests == [4])
        #expect(harness.coordinator.enginePhase == .ended)
        #expect(await harness.engine.playCount == 1)
    }

    @Test func remotePlayAfterMovingBackFromTheEndGoesOnFromThere() async {
        let harness = PlayerHarness()
        await harness.loadAndStart()
        harness.engine.emit(.ended)
        await awaitObservation { harness.coordinator.enginePhase == .ended }

        await harness.coordinator.perform(.seekBook(30_000))
        #expect(harness.coordinator.enginePhase == .paused)
        #expect(await Array(harness.engine.commandLog.suffix(2)) == ["pause", "seek"])
        await harness.coordinator.perform(.play)

        #expect(harness.facts.playRequests.isEmpty)
        #expect(await harness.engine.lastSeekMs == 30_000)
        #expect(await harness.engine.playCount == 2)
    }

    /// While the coordinator holds the book, a remote play resumes the engine; it does not bother the shared player.
    @Test func remotePlayWhileHeldResumesTheEngine() async {
        let harness = PlayerHarness()
        await harness.loadAndStart()
        await harness.run(.pause)
        harness.coordinator.remotePlay()
        await harness.engine.waitForPlayCount(2)
        #expect(harness.facts.playRequests.isEmpty)
    }
}
