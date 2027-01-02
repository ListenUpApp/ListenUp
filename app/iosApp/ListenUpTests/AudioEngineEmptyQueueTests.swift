import AVFoundation
import Foundation
import Testing
@testable import ListenUp

/// The real engine on silent files: a book never sits in front of a spinner because its player has nothing to play.
@Suite("The engine doesn't lose its queue", .serialized)
struct AudioEngineEmptyQueueTests {
    private typealias Silence = AudioEngineStopTests

    /// The player moves on by itself on a thread of its own. A queue rebuilt before that lands loses its first file.
    @Test("The end of a file whose stop has gone leaves the queue to the player, which is about to move on")
    func leavesTheQueueToThePlayer() async throws {
        let files = try Silence.files(2, lastSeconds: 30)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_500))
        try await Silence.play(engine, toStopAtMs: 1_999)
        await engine.setStop(atMs: nil)
        await engine.seek(toMs: 1_000)
        await awaitUntil(timeout: .seconds(10)) { await engine.hasMoveLanded }
        await engine.play()
        let item = try #require(await engine.playingItemId)

        // Slowly, so that the file's last moment is long enough to be met.
        await engine.setRate(0.1)
        await engine.seek(toMs: 1_920)
        var hasArrived = false
        await awaitUntil(timeout: .seconds(10)) {
            hasArrived = await engine.endArrivesBeforeTheMove()
            return hasArrived
        }
        let atTheEnd = await engine.whereItIs
        try #require(hasArrived, "\(atTheEnd)")
        #expect(await engine.queuedSegments == [0, 1])
        #expect(await engine.firstQueuedItemId == item)

        await engine.setRate(1)
        await awaitUntil(timeout: .seconds(10)) { await engine.isPlaying(segment: 1) }
        let whereItIs = await engine.whereItIs
        #expect(await engine.isPlaying(segment: 1), "\(whereItIs)")
        #expect(await Silence.ends(engine).contains(.ended) == false)
    }

    @Test("A book whose queue is empty starts again at its place, once, and is reported the next time")
    func startsAgainOnce() async throws {
        let files = try Silence.files(2)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 2_500))
        await engine.play()

        await engine.loseQueue()
        await engine.recoverEmptyQueue()
        #expect(await engine.currentSegmentIndex == 1)
        #expect(await engine.player.rate > 0)
        #expect(await engine.intendedMs >= 2_500)

        await engine.loseQueue()
        await engine.recoverEmptyQueue()
        #expect(await engine.hasRunOut)
        #expect(await engine.isPlayRequested == false)
        #expect(await Self.failures(engine).count == 1)
    }

    @Test("It notices by itself")
    func noticesByItself() async throws {
        let files = try Silence.files(1, lastSeconds: 30)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 500))
        await engine.play()

        await engine.loseQueue()
        await awaitUntil(timeout: .seconds(10)) { await engine.isPlaying(segment: 0) }
        let whereItIs = await engine.whereItIs
        #expect(await engine.isPlaying(segment: 0), "\(whereItIs)")
        #expect(await Self.failures(engine).isEmpty)
    }

    @Test("A move earns it another start, and a pause none")
    func aMoveAllowsAnother() async throws {
        let files = try Silence.files(2)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 500))
        await engine.play()
        await engine.loseQueue()
        await engine.recoverEmptyQueue()

        await engine.seek(toMs: 2_500)
        await engine.loseQueue()
        await engine.pause()
        await engine.recoverEmptyQueue()
        #expect(await engine.hasRunOut)

        await engine.play()
        await engine.recoverEmptyQueue()
        #expect(await engine.currentSegmentIndex == 1)
        #expect(await Self.failures(engine).isEmpty)
    }

    @Test("A book that has ended stays ended")
    func leavesAnEndedBookAlone() async throws {
        let files = try Silence.files(1)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_500))
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.emptyQueue == .bookEnded }
        await awaitUntil(timeout: .seconds(10)) { await engine.hasRunOut }

        await engine.recoverEmptyQueue()
        #expect(await engine.hasRunOut)
        #expect(await Silence.ends(engine) == [.ended])
    }

    /// Every failure the engine reported, once it is released.
    private static func failures(_ engine: AudioEngine) async -> [AudioEngineEvent] {
        await engine.release()
        var failures: [AudioEngineEvent] = []
        for await event in engine.events {
            if case .failed = event { failures.append(event) }
        }
        return failures
    }
}
