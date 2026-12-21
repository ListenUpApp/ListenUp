import AVFoundation
import Testing
@testable import ListenUp

@Suite("Zero volume policy")
struct ZeroVolumePolicyTests {
    /// What the policy answers, in turn, to a playing book at each volume.
    private func pauses(playPressedAtZero: Bool, atZero volumes: [Bool]) -> [Bool] {
        var policy = ZeroVolumePolicy()
        policy.playPressed()
        _ = policy.shouldPause(isPlaying: true, isSilent: playPressedAtZero)
        return volumes.map { policy.shouldPause(isPlaying: true, isSilent: $0) }
    }

    @Test func arrivingAtZeroWhilePlayingPauses() {
        #expect(pauses(playPressedAtZero: false, atZero: [false, true]) == [false, true])
    }

    @Test func aPausedBookIsLeftAlone() {
        var policy = ZeroVolumePolicy()
        let pauses = policy.shouldPause(isPlaying: false, isSilent: true)
        #expect(pauses == false)
    }

    @Test func playPressedAtZeroPlaysUntilTheVolumeHasBeenUpAgain() {
        #expect(pauses(playPressedAtZero: true, atZero: [true, true, false, true]) == [false, false, false, true])
    }

    @Test func whatTheVolumeSaidBeforeTheBookPlayedDoesNotCount() {
        var policy = ZeroVolumePolicy()
        policy.playPressed()
        _ = policy.shouldPause(isPlaying: false, isSilent: false)
        let pauses = policy.shouldPause(isPlaying: true, isSilent: true)
        #expect(pauses == false)
    }

    @Test func onlyZeroIsSilent() {
        #expect(ZeroVolumePolicy.isSilent(volume: 0, outputs: [.builtInSpeaker]))
        #expect(ZeroVolumePolicy.isSilent(volume: 0, outputs: [.bluetoothA2DP]))
        #expect(ZeroVolumePolicy.isSilent(volume: 0.0625, outputs: [.builtInSpeaker]) == false)
    }

    @Test("An output with its own volume is never silent", arguments: [
        AVAudioSession.Port.airPlay, .carAudio, .HDMI, .lineOut
    ])
    func outputsWithTheirOwnVolume(port: AVAudioSession.Port) {
        #expect(ZeroVolumePolicy.isSilent(volume: 0, outputs: [port]) == false)
    }
}

/// The volume turned down to zero under a playing book. `clock` is the test's, so the two seconds are counted, never
/// waited; a check that nothing pauses reads `isCountingDown` once `session.settle` says every event is handled.
@Suite("Pausing at zero volume", .serialized)
struct ZeroVolumePauseTests {
    private let session = AudioSessionPoster()

    private func playingHarness() async -> PlayerHarness {
        let harness = PlayerHarness(notificationCenter: session.center)
        await harness.loadAndStart()
        await awaitObservation { harness.coordinator.isPlaying }
        return harness
    }

    /// The wait has begun by itself: `settle` would not do here, since its route change asks the question again.
    private func waitForCountdown(_ harness: PlayerHarness) async throws {
        await awaitUntil { harness.clock.hasSleeper }
        try #require(harness.clock.hasSleeper)
    }

    private func waitOutSilence(_ harness: PlayerHarness) async throws {
        try await waitForCountdown(harness)
        harness.clock.advance(by: .seconds(2))
        await awaitObservation { harness.coordinator.enginePhase == .paused }
    }

    private func expectKeepsPlaying(_ harness: PlayerHarness) async {
        await session.settle(harness)
        #expect(harness.coordinator.zeroVolumePause.isCountingDown == false)
        #expect(harness.coordinator.isPlaying)
        #expect(await harness.engine.didPause == false)
    }

    @Test("Two seconds at zero pauses the book, records the pause and tells the shared player")
    func pausesAfterTheWait() async throws {
        let harness = await playingHarness()

        harness.volume.turn(toZero: true)
        try await waitForCountdown(harness)
        harness.clock.advance(by: .milliseconds(1999))
        await session.settle(harness)
        #expect(harness.coordinator.zeroVolumePause.isCountingDown)
        #expect(harness.coordinator.isPlaying)

        harness.clock.advance(by: .milliseconds(1))
        await awaitObservation { harness.coordinator.enginePhase == .paused }
        #expect(await harness.engine.didPause)
        #expect(harness.progress.pausedCalls.count == 1)
        #expect(harness.facts.phases.last == .paused)
    }

    @Test("Volume back up inside the two seconds cancels the pause")
    func sweepingPastZeroKeepsPlaying() async throws {
        let harness = await playingHarness()

        harness.volume.turn(toZero: true)
        try await waitForCountdown(harness)
        harness.volume.turn(toZero: false)
        await awaitUntil { !harness.clock.hasSleeper }
        #expect(harness.clock.hasSleeper == false)

        await expectKeepsPlaying(harness)
    }

    @Test("Turning the volume back up after the pause does not start the book")
    func volumeUpNeverResumes() async throws {
        let harness = await playingHarness()
        harness.volume.turn(toZero: true)
        try await waitOutSilence(harness)

        harness.volume.turn(toZero: false)
        await session.settle(harness)

        #expect(harness.coordinator.isPlaying == false)
        #expect(await harness.engine.playCount == 1)
    }

    @Test("Play pressed at zero plays, however the volume repeats itself")
    func playAtZeroPlays() async throws {
        let harness = await playingHarness()
        harness.volume.turn(toZero: true)
        try await waitOutSilence(harness)

        await harness.run(.play)
        harness.volume.turn(toZero: true)
        await session.settle(harness)

        #expect(harness.coordinator.zeroVolumePause.isCountingDown == false)
        #expect(harness.coordinator.isPlaying)
        #expect(await harness.engine.playCount == 2)
    }

    @Test("A book loaded at zero plays")
    func loadAtZeroPlays() async {
        let harness = PlayerHarness(notificationCenter: session.center)
        harness.volume.turn(toZero: true)
        await harness.loadAndStart()
        await awaitObservation { harness.coordinator.isPlaying }

        await expectKeepsPlaying(harness)
    }

    @Test("A volume that only reads zero once the book has loaded was at zero when play was pressed")
    func loadWithAnOldReadingPlays() async {
        let harness = PlayerHarness(notificationCenter: session.center)
        await harness.engine.setBlockLoad(true)
        harness.instructions.send(.load(bookId: "book1", prepared: .fixture()))
        await harness.engine.waitForLoadEntered()

        harness.volume.turn(toZero: true)
        await session.settle(harness)
        #expect(harness.coordinator.zeroVolumePause.isCountingDown == false)
        #expect(harness.coordinator.playWhenLoaded)

        await harness.engine.releaseLoad()
        await awaitObservation { harness.coordinator.isPlaying }
        await expectKeepsPlaying(harness)
    }

    @Test("Play after a long pause reads the volume again once the session is active")
    func playWithAnOldReadingPlays() async {
        let harness = await playingHarness()
        await harness.run(.pause)
        let volume = harness.volume
        await harness.engine.setOnActivate { volume.correctUnheard(toZero: true) }

        await harness.run(.play)
        await session.settle(harness)

        #expect(harness.volume.isSilent)
        #expect(harness.coordinator.zeroVolumePause.isCountingDown == false)
        #expect(harness.coordinator.isPlaying)
    }

    @Test("Play pressed on a book already playing at zero keeps it playing")
    func playWhilePlayingAtZeroPlays() async throws {
        let harness = await playingHarness()
        harness.volume.turn(toZero: true)
        try await waitForCountdown(harness)

        await harness.run(.play)

        await expectKeepsPlaying(harness)
    }

    @Test("Play pressed on a book already playing does not excuse a later turn to zero")
    func playWhilePlayingAudiblyStillPausesLater() async throws {
        let harness = await playingHarness()
        await harness.run(.play)
        harness.volume.turn(toZero: true)
        try await waitOutSilence(harness)
    }

    @Test("A dropped stream recovering inside the two seconds is not a press of play")
    func recoveryIsNotAPress() async throws {
        let harness = await playingHarness()
        harness.volume.turn(toZero: true)
        try await waitForCountdown(harness)
        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await awaitUntil { !harness.clock.hasSleeper }

        await harness.run(.load(bookId: "book1", prepared: .fixture(), generation: 1, isPlayPressed: false))

        try await waitOutSilence(harness)
    }

    @Test("A book chosen at zero goes on playing after its stream drops and recovers")
    func recoveryKeepsTheChoice() async {
        let harness = PlayerHarness(notificationCenter: session.center)
        harness.volume.turn(toZero: true)
        await harness.loadAndStart()
        await awaitObservation { harness.coordinator.isPlaying }
        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await awaitObservation { harness.coordinator.engineBook == nil }

        await harness.run(.load(bookId: "book1", prepared: .fixture(), generation: 1, isPlayPressed: false))
        await awaitObservation { harness.coordinator.isPlaying }
        await session.settle(harness)

        #expect(harness.coordinator.zeroVolumePause.isCountingDown == false)
        #expect(harness.coordinator.isPlaying)
    }

    @Test("Another book started inside the two seconds plays")
    func switchingBooksAtZeroPlays() async throws {
        let harness = await playingHarness()
        harness.volume.turn(toZero: true)
        try await waitForCountdown(harness)

        await harness.loadAndStart("book2")
        await session.settle(harness)

        #expect(harness.coordinator.zeroVolumePause.isCountingDown == false)
        #expect(harness.coordinator.pauseCause == nil)
    }

    @Test("A call that ends after the pause does not start the book")
    func laterInterruptionDoesNotResume() async throws {
        let harness = await playingHarness()
        harness.volume.turn(toZero: true)
        try await waitOutSilence(harness)

        session.interruptionBegan()
        session.interruptionEnded(shouldResume: true)
        await session.settle(harness)

        #expect(harness.coordinator.isPlaying == false)
        #expect(await harness.engine.playCount == 1)
    }

    @Test("Zero during a call pauses nothing of its own: the call's end still resumes the book")
    func zeroDuringAnInterruptionDoesNotCancelItsResume() async {
        let harness = await playingHarness()
        session.interruptionBegan()
        await awaitObservation { harness.coordinator.enginePhase == .paused }

        harness.volume.turn(toZero: true)
        await session.settle(harness)
        #expect(harness.coordinator.zeroVolumePause.isCountingDown == false)
        #expect(harness.coordinator.pauseCause == .interruption)
        harness.volume.turn(toZero: false)
        session.interruptionEnded(shouldResume: true)

        await awaitObservation { harness.coordinator.isPlaying }
        await session.settle(harness)
        #expect(harness.coordinator.zeroVolumePause.isCountingDown == false)
    }

    @Test("Muted through Siri: the book Siri hands back in silence pauses")
    func silenceLeftByAnInterruptionPausesAfterIt() async throws {
        let harness = await playingHarness()
        session.interruptionBegan()
        await awaitObservation { harness.coordinator.enginePhase == .paused }
        harness.volume.turn(toZero: true)
        session.interruptionEnded(shouldResume: true)

        try await waitOutSilence(harness)
    }

    @Test("A route change at an audible volume pauses nothing")
    func routeChangeAloneDoesNotPause() async {
        let harness = await playingHarness()

        session.routeChanged(.newDeviceAvailable)

        await expectKeepsPlaying(harness)
    }

    @Test("Moving to an output with its own volume inside the two seconds cancels the pause")
    func routeChangeRereadsTheVolume() async throws {
        let harness = await playingHarness()
        harness.volume.turn(toZero: true)
        try await waitForCountdown(harness)

        harness.volume.moveToOutputWithItsOwnVolume()
        session.routeChanged(.newDeviceAvailable)

        await expectKeepsPlaying(harness)
    }
}
