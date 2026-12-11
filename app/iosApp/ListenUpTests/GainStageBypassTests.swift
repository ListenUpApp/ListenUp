import AVFoundation
import Foundation
import Testing
@testable import ListenUp

/// A book that will not start is tried once more without the volume-boost stage (#1839).
@Suite("Starting without the volume stage")
struct GainStageBypassTests {
    nonisolated static let unknown = PlaybackItemFailure(
        domain: AVFoundationErrorDomain, code: AVError.Code.unknown.rawValue)
    nonisolated static let reset = PlaybackItemFailure(
        domain: AVFoundationErrorDomain, code: AVError.Code.mediaServicesWereReset.rawValue)

    @Test func aFailedStartIsTriedOnceWithoutTheStage() {
        var bypass = GainStageBypass()

        let firstAnswer = bypass.bypass(after: Self.unknown)
        #expect(firstAnswer)
        #expect(bypass.isBypassed)
        let secondAnswer = bypass.bypass(after: Self.unknown)
        #expect(!secondAnswer)
    }

    @Test(arguments: [
        PlaybackItemFailure(domain: NSURLErrorDomain, code: NSURLErrorTimedOut),
        PlaybackItemFailure(domain: AVFoundationErrorDomain, code: AVError.Code.decodeFailed.rawValue),
        PlaybackItemFailure(domain: AVFoundationErrorDomain, code: AVError.Code.fileFormatNotRecognized.rawValue),
        reset
    ])
    func aFailureWithAKnownCauseKeepsTheStage(_ failure: PlaybackItemFailure) {
        var bypass = GainStageBypass()

        let answer = bypass.bypass(after: failure)
        #expect(!answer)
        #expect(!bypass.isBypassed)
    }

    @Test func aBookThatHasPlayedKeepsTheStage() {
        var bypass = GainStageBypass()

        let neededBypass = bypass.notePlayed()
        #expect(!neededBypass)
        let answer = bypass.bypass(after: Self.unknown)
        #expect(!answer)
    }

    @Test func playingAfterABypassIsNotedOnce() {
        var bypass = GainStageBypass()
        _ = bypass.bypass(after: Self.unknown)

        let firstNote = bypass.notePlayed()
        #expect(firstNote)
        let secondNote = bypass.notePlayed()
        #expect(!secondNote)
    }

    @Test func onlyAnExpiredSessionIsWorthARebuild() {
        let expired = NSError(domain: NSOSStatusErrorDomain, code: 561_210_739)
        let busy = NSError(domain: NSOSStatusErrorDomain, code: AVAudioSession.ErrorCode.isBusy.rawValue)

        #expect(AudioEngine.isExpiredSession(expired))
        #expect(!AudioEngine.isExpiredSession(busy))
    }
}

@Suite("The audio output in a failure's log line")
struct AudioOutputTests {
    @Test func namesTheKindOfOutputAndItsRate() {
        #expect(AudioOutput.describe(ports: [.bluetoothA2DP], sampleRate: 44_100) == "BluetoothA2DPOutput at 44100 Hz")
    }

    @Test func saysSoWhenThereIsNone() {
        #expect(AudioOutput.describe(ports: [], sampleRate: 48_000) == "no output at 48000 Hz")
    }
}

/// The real engine on a silent file, with the failure iOS reported on #1839 handed to it.
@Suite("The engine starts without the volume stage", .serialized)
struct AudioEngineStartRecoveryTests {
    /// Ten seconds of silence.
    private func silentSegment() throws -> ListenUp.AudioSegment {
        let url = FileManager.default.temporaryDirectory.appending(path: "silence-\(UUID().uuidString).caf")
        let format = try #require(AVAudioFormat(standardFormatWithSampleRate: 44_100, channels: 1))
        let buffer = try #require(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 441_000))
        buffer.frameLength = buffer.frameCapacity
        try AVAudioFile(forWriting: url, settings: format.settings).write(from: buffer)
        return ListenUp.AudioSegment(url: url, durationMs: 10_000, offsetMs: 0)
    }

    @Test func aFailureRightAfterTheStartPlaysAgainWithoutTheTap() async throws {
        let segment = try silentSegment()
        defer { try? FileManager.default.removeItem(at: segment.url) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: [segment], startPositionMs: 0))
        #expect(await engine.hasTap == true)
        await engine.play()

        let failed = try #require(await engine.currentItemId)
        await engine.handle(.itemFailedToPlay(failed, GainStageBypassTests.unknown))
        // AVFoundation posts it twice; the second must not fail the new start.
        await engine.handle(.itemFailedToPlay(failed, GainStageBypassTests.unknown))
        await engine.handle(.itemStatus(failed, .failed, errorMessage: nil, failure: GainStageBypassTests.unknown))

        #expect(await engine.currentItemId != failed)
        #expect(await engine.hasTap == false)
        #expect(await engine.player.rate > 0)
        #expect(await Self.drain(engine).filter(\.isAboutTheStart) == [
            .volumeBoostAvailable(true), .volumeBoostAvailable(false)
        ])
    }

    @Test func aSecondFailureIsReported() async throws {
        let segment = try silentSegment()
        defer { try? FileManager.default.removeItem(at: segment.url) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: [segment], startPositionMs: 0))

        for _ in 1...2 {
            let item = try #require(await engine.currentItemId)
            await engine.handle(.itemFailedToPlay(item, GainStageBypassTests.unknown))
        }

        let failure = EngineFailure.couldNotStart(detail: "AVFoundationErrorDomain -11800")
        #expect(await Self.drain(engine).contains(.failed(failure)))
    }

    @Test func aFailureDuringTheLoadStillLoads() async throws {
        let segment = try silentSegment()
        defer { try? FileManager.default.removeItem(at: segment.url) }
        let engine = AudioEngine()
        async let loaded = engine.load(segments: [segment], startPositionMs: 2_000)
        await awaitUntil { await engine.startVerdict != nil }
        let failed = try #require(await engine.startVerdict?.itemId)

        await engine.handle(.itemFailedToPlay(failed, GainStageBypassTests.unknown))

        #expect(await loaded)
        #expect(await engine.hasTap == false)
        await engine.release()
    }

    /// An item that fails just after becoming ready used to be forgotten: the book sat loading with no error.
    @Test(arguments: [0, 2_000] as [Int64])
    func aFailureBeforeTheSeekIsNotForgotten(startMs: Int64) async throws {
        let segment = try silentSegment()
        defer { try? FileManager.default.removeItem(at: segment.url) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: [segment], startPositionMs: startMs))

        #expect(await engine.startAfterTheItemFailed(GainStageBypassTests.unknown, at: startMs))

        #expect(await engine.hasTap == false)
        await engine.release()
    }

    @Test func theNextLoadTriesTheTapAgain() async throws {
        let segment = try silentSegment()
        defer { try? FileManager.default.removeItem(at: segment.url) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: [segment], startPositionMs: 0))
        let failed = try #require(await engine.currentItemId)
        await engine.handle(.itemFailedToPlay(failed, GainStageBypassTests.unknown))

        try #require(await engine.load(segments: [segment], startPositionMs: 0))

        #expect(await engine.hasTap == true)
        await engine.release()
    }

    @Test func aMediaServicesResetReplacesThePlayerOnTheNextLoad() async throws {
        let segment = try silentSegment()
        defer { try? FileManager.default.removeItem(at: segment.url) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: [segment], startPositionMs: 0))
        let deadPlayer = await ObjectIdentifier(engine.player)
        let item = try #require(await engine.currentItemId)

        await engine.handle(.itemStatus(item, .failed, errorMessage: nil, failure: GainStageBypassTests.reset))
        try #require(await engine.load(segments: [segment], startPositionMs: 0))

        #expect(await ObjectIdentifier(engine.player) != deadPlayer)
        #expect(await engine.hasTap == true)
        await engine.release()
    }

    /// Everything the engine reported, once it is released.
    private static func drain(_ engine: AudioEngine) async -> [AudioEngineEvent] {
        await engine.release()
        var events: [AudioEngineEvent] = []
        for await event in engine.events { events.append(event) }
        return events
    }
}

private extension AudioEngineEvent {
    nonisolated var isAboutTheStart: Bool {
        switch self {
        case .failed, .volumeBoostAvailable: true
        default: false
        }
    }
}

private extension AudioEngine {
    /// Start again as `load` does, with the current item ready and its failure already in.
    func startAfterTheItemFailed(_ failure: PlaybackItemFailure, at positionMs: Int64) async -> Bool {
        guard let itemId = currentItemId else { return false }
        pendingStartFailure = (itemId, failure)
        return await startDecoding(at: positionMs)
    }

    var currentItemId: ObjectIdentifier? { player.currentItem.map(ObjectIdentifier.init) }
    var hasTap: Bool? { player.currentItem.map { $0.audioMix != nil } }
}
