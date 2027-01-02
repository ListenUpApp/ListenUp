import AVFoundation
import Foundation
import Testing
@testable import ListenUp

/// The real engine on silent files, one of which can't be played. AVFoundation leaves such a file by itself and goes on
/// with the next, sometimes before its failure has arrived, so what the player holds by then is not where the book is.
@Suite("A file that can't be played keeps the place", .serialized)
struct AudioEngineBadFileTests {
    private typealias Silence = AudioEngineStopTests

    /// Three files of two seconds, `bad` of which is no audio at all.
    private static func files(bad: Int) throws -> [ListenUp.AudioSegment] {
        let files = try Silence.files(3)
        try Data("not sound".utf8).write(to: files[bad].url)
        return files
    }

    private static func events(_ engine: AudioEngine) async -> [AudioEngineEvent] {
        await engine.release()
        var events: [AudioEngineEvent] = []
        for await event in engine.events { events.append(event) }
        return events
    }

    /// What the coordinator takes for the place: the last position before the failure.
    private static func placeAtFailure(_ events: [AudioEngineEvent]) throws -> (ms: Int64, rate: Double) {
        let failedAt = try #require(events.firstIndex { if case .failed = $0 { true } else { false } })
        let places = events[..<failedAt].compactMap { event -> (Int64, Double)? in
            if case .position(let ms, let rate) = event { (ms, rate) } else { nil }
        }
        return try #require(places.last)
    }

    /// The file fails, and the player is well into the next one by the time that arrives.
    private static func fails(
        _ engine: AudioEngine, segment index: Int, byStatus: Bool,
        with failure: PlaybackItemFailure = PlaybackItemFailure(domain: AVFoundationErrorDomain, code: -11_800)
    ) async {
        let nextMs = await engine.segments[index + 1].offsetMs + 100
        await engine.movesOn(past: index)
        await awaitUntil(timeout: .seconds(10)) { await engine.positionMs > nextMs }
        await engine.failureArrives(segment: index, byStatus: byStatus, with: failure)
    }

    // MARK: - The player has moved on before the failure arrives

    @Test("The place is the start of a file that never played", arguments: [true, false])
    func neverPlayed(byStatus: Bool) async throws {
        let files = try Silence.files(3)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_000))
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.placeMs >= 1_500 }

        await Self.fails(engine, segment: 1, byStatus: byStatus)
        #expect(await engine.player.rate == 0)
        #expect(await engine.isPlayRequested == false)

        let place = try Self.placeAtFailure(await Self.events(engine))
        #expect(place.ms == 2_000)
        #expect(place.rate == 0)
    }

    @Test("The place is the last one heard in a file that broke off", arguments: [true, false])
    func brokeOff(byStatus: Bool) async throws {
        let files = try Silence.files(3)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 2_300))
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.placeMs >= 2_900 }
        let heardMs = await engine.placeMs
        try #require(heardMs >= 2_900)

        await Self.fails(engine, segment: 1, byStatus: byStatus)
        let place = try Self.placeAtFailure(await Self.events(engine))
        #expect(place.ms >= heardMs && place.ms < 4_000, "\(place.ms)")
    }

    /// iOS's decoder refuses some starts, which the engine answers by starting a little earlier: in the same file, from
    /// where the book was, not from where the player went.
    @Test("A file the decoder gave up on starts again in that file")
    func decoderGaveUp() async throws {
        let files = try Silence.files(3)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 2_300))
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.placeMs >= 3_200 }
        let heardMs = await engine.placeMs
        try #require(heardMs >= 3_200)

        await Self.fails(
            engine, segment: 1, byStatus: false,
            with: PlaybackItemFailure(domain: AVFoundationErrorDomain, code: AVError.Code.decodeFailed.rawValue))
        #expect(await engine.currentSegmentIndex == 1)
        let intendedMs = await engine.intendedMs
        #expect(intendedMs >= heardMs && intendedMs < 4_000, "\(intendedMs)")
        await engine.release()
    }

    // MARK: - A file that really can't be played

    /// The player can be past the file before its status is watched. Nothing else says that it failed: the book would play
    /// on without it, and end.
    @Test("A bad file the player is already past is still reported")
    func skippedUnseen() async throws {
        let files = try Self.files(bad: 1)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_300))
        await engine.looksAway()
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.currentSegmentIndex == 2 }
        await engine.observeCurrentItemTransitions()

        await awaitUntil(timeout: .seconds(1)) { await engine.isPlayRequested == false }
        let events = await Self.events(engine)
        #expect(try Self.placeAtFailure(events).ms == 2_000)
        #expect(!events.contains(.ended))
    }

    @Test("Retry at a bad file fails again and doesn't start the next one", arguments: [2_000, 2_700] as [Int64])
    func retryAtABadFile(placeMs: Int64) async throws {
        for _ in 0..<8 {
            let files = try Self.files(bad: 1)
            defer { Silence.remove(files) }
            let engine = AudioEngine()
            #expect(await engine.load(segments: files, startPositionMs: placeMs) == false)
            #expect(await engine.player.rate == 0)
            await engine.release()
        }
    }

    /// The queue a start replaced can still report. Taken for the new item's, that would start a bad file, or use up the
    /// seek that waits for the new item.
    @Test("An item of an earlier queue that gets ready counts for nothing")
    func lateReadiness() async throws {
        let files = try Silence.files(3)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 500))
        let isStillWaiting = await engine.oldItemGetsReady(afterSeekToMs: 2_500)
        #expect(isStillWaiting)
        await engine.release()
    }

    /// The player can leave the file while it still loads. It is then ready to play, but not what was asked for.
    @Test("A load whose file the player has left fails")
    func loadLeavesItsFile() async throws {
        let files = try Silence.files(3)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        async let isLoaded = engine.load(segments: files, startPositionMs: 2_700)
        await awaitUntil(timeout: .seconds(10)) { await engine.isLoading }
        await engine.movesOn(past: 1)
        #expect(await isLoaded == false)
        #expect(await engine.player.rate == 0)
        await engine.release()
    }

    /// The coordinator over the real engine, as in the app. How far the player gets before the
    /// failure arrives varies, so this runs a few times.
    @Test("The book is left where the listener was, not finished, and the next file is not heard", arguments: [1, 2])
    func theBookKeepsItsPlace(bad: Int) async throws {
        for _ in 0..<8 {
            let files = try Self.files(bad: bad)
            defer { Silence.remove(files) }
            let engine = AudioEngine()
            let (progress, facts) = (FakeProgressReporting(), FakeEngineFacts())
            let coordinator = PlayerCoordinator(
                instructions: FakeEngineInstructions(), facts: facts, progress: progress, engine: engine,
                system: SystemIntegration(), skipIntervals: nil, heldParts: FakeHeldParts(),
                notificationCenter: NotificationCenter(), outputVolume: FakeOutputVolume(), clock: ManualClock())
            let startMs = files[bad].offsetMs - 700
            await coordinator.execute(.load(bookId: "book1", prepared: .of(files, resumeMs: startMs), generation: 0))

            await awaitUntil(timeout: .seconds(10)) { !progress.savedNow.isEmpty }
            #expect(facts.failures.count == 1)
            // A file can play a hair longer than the book says.
            let placeMs = try #require(progress.savedNow.first?.1)
            #expect((files[bad].offsetMs..<files[bad].offsetMs + 50).contains(placeMs), "\(placeMs)")
            #expect(progress.savedNow.count == 1)
            #expect(progress.pausedCalls.map(\.1) == [placeMs])
            #expect(progress.finished.isEmpty)
            try await Task.sleep(for: .milliseconds(300))
            let whereItIs = await engine.whereItIs
            #expect(await engine.player.rate == 0, "\(whereItIs)")
            #expect(await engine.elapsedMs < 50, "\(whereItIs)")
            await engine.release()
        }
    }
}

private extension ListenUp.PreparedPlayback {
    static func of(_ files: [ListenUp.AudioSegment], resumeMs: Int64) -> ListenUp.PreparedPlayback {
        ListenUp.PreparedPlayback(
            bookTitle: "T", bookAuthor: "A", bookNarrator: "N", coverPath: nil, resumeSpeed: 1, resumeBoostDb: 0,
            measuredGainDb: nil, normalizationGainDb: nil, resumePositionMs: resumeMs, chapters: [],
            timeline: PreparedTimeline(totalDurationMs: files.last?.endOffsetMs ?? 0, files: files.map {
                PreparedFile(
                    localPath: $0.url.path, streamingUrl: "", durationMs: $0.durationMs, startOffsetMs: $0.offsetMs)
            }),
            audioId: nil)
    }
}
