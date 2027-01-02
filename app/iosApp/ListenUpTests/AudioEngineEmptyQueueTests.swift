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

    /// The stop was close enough to the end that no position shows the file has played past it.
    @Test("A last file shorter than the book says ends the book, though a stop near its end has gone")
    func endsWithAShortLastFile() async throws {
        let files = try Silence.files(1, statedMs: 10_000)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_500))
        await engine.setRate(0.1)
        await engine.setStop(atMs: 1_900)
        await engine.play()
        await engine.setStop(atMs: nil)
        #expect(await engine.liftedStopMs == 1_900)
        await engine.seek(toMs: 1_920)

        var hasArrived = false
        await awaitUntil(timeout: .seconds(10)) {
            hasArrived = await engine.endArrivesBeforeTheMove()
            return hasArrived
        }
        let whereItIs = await engine.whereItIs
        try #require(hasArrived, "\(whereItIs)")
        #expect(await engine.emptyQueue == .bookEnded)
        #expect(await Silence.ends(engine).contains(.ended))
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
        let placeMs = await engine.placeMs
        await engine.recoverEmptyQueue()
        #expect(await engine.hasRunOut)
        #expect(await engine.isPlayRequested == false)

        // Its place comes first: the coordinator saves where its own clock stands when the failure arrives.
        let events = await Self.events(engine)
        let failedAt = try #require(events.firstIndex { if case .failed = $0 { true } else { false } })
        #expect(failedAt > 0 && events[failedAt - 1] == .position(ms: placeMs, rate: 0))
    }

    @Test("A pause or a move calls off the look at an empty queue")
    func callsOffTheWatch() async throws {
        let files = try Silence.files(2)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 500))
        await engine.play()
        await engine.loseQueue()
        await awaitUntil(timeout: .seconds(10)) { await engine.isWatchingEmptyQueue }
        #expect(await engine.isWatchingEmptyQueue)

        await engine.pause()
        #expect(await engine.isWatchingEmptyQueue == false)
        await engine.play()
        #expect(await engine.isWatchingEmptyQueue)
        await engine.seek(toMs: 2_100)
        #expect(await engine.isWatchingEmptyQueue == false)
        await engine.release()
    }

    @Test("With nothing to play the player's time is no place in the book")
    func aTickWithoutAFile() async throws {
        let files = try Silence.files(2)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 2_500))
        await engine.loseQueue()

        await engine.handle(.periodicTick)
        #expect(await engine.placeMs >= 2_500)
        for event in await Self.events(engine) {
            if case .position(let placeMs, _) = event { #expect(placeMs >= 2_000) }
        }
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

    /// What the coordinator does when the listener moves back into a book that has ended.
    @Test("Paused at its end and moved back into, a book stays silent")
    func staysSilentAfterTheEnd() async throws {
        let files = try Silence.files(2)
        defer { Silence.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 3_500))
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.emptyQueue == .bookEnded }
        await awaitUntil(timeout: .seconds(10)) { await engine.hasRunOut }
        try #require(await engine.hasRunOut)

        await engine.pause()
        await engine.seek(toMs: 500)
        #expect(await engine.currentSegmentIndex == 0)
        #expect(await engine.isPlayRequested == false)
        #expect(await engine.player.rate == 0)
        // Nor does the player start by itself once the file is ready.
        try await Task.sleep(for: .milliseconds(500))
        #expect(await engine.player.rate == 0)
        await engine.release()
    }

    /// Every failure the engine reported, once it is released.
    private static func failures(_ engine: AudioEngine) async -> [AudioEngineEvent] {
        await events(engine).filter { if case .failed = $0 { true } else { false } }
    }

    /// Everything the engine reported, once it is released.
    private static func events(_ engine: AudioEngine) async -> [AudioEngineEvent] {
        await engine.release()
        var events: [AudioEngineEvent] = []
        for await event in engine.events { events.append(event) }
        return events
    }
}
