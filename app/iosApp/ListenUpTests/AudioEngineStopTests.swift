import AVFoundation
import Foundation
import Testing
@testable import ListenUp

/// The real engine on silent files: only AVFoundation can say what happens at an end time.
@Suite("The engine stops by itself", .serialized)
struct AudioEngineStopTests {
    /// Silent files of two seconds each, one after the other. The book may say that they are longer.
    private static func files(_ count: Int, statedMs: Int64 = 2_000) throws -> [ListenUp.AudioSegment] {
        try (0..<count).map { index in
            let url = FileManager.default.temporaryDirectory.appending(path: "stop-\(UUID().uuidString).caf")
            let format = try #require(AVAudioFormat(standardFormatWithSampleRate: 44_100, channels: 1))
            let buffer = try #require(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 88_200))
            buffer.frameLength = buffer.frameCapacity
            try AVAudioFile(forWriting: url, settings: format.settings).write(from: buffer)
            return ListenUp.AudioSegment(url: url, durationMs: statedMs, offsetMs: Int64(index) * statedMs)
        }
    }

    private static func remove(_ files: [ListenUp.AudioSegment]) {
        for file in files { try? FileManager.default.removeItem(at: file.url) }
    }

    /// Everything the engine reported about an end, once it is released.
    private static func ends(_ engine: AudioEngine) async -> [AudioEngineEvent] {
        await engine.release()
        var ends: [AudioEngineEvent] = []
        for await event in engine.events {
            switch event {
            case .ended, .reachedStop: ends.append(event)
            default: break
            }
        }
        return ends
    }

    // MARK: - Where the stop is put

    @Test("An ordinary book's files keep their ends, and its queue moves on")
    func ordinaryBook() async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 0))
        #expect(await engine.endTimesMs == [nil, nil])
        #expect(await engine.pausesAtItemEnd == false)

        await engine.seek(toMs: 3_500)
        #expect(await engine.endTimesMs == [nil])
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasRunOut }
        #expect(await engine.pausesAtItemEnd == false)
        try await Task.sleep(for: .milliseconds(200))
        #expect(await Self.ends(engine) == [.ended])
    }

    @Test("A stop is on its own file only, and the queue pauses only while that file plays")
    func stopInALaterFile() async throws {
        let files = try Self.files(3)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 0))

        await engine.setStop(atMs: 2_999)
        #expect(await engine.endTimesMs == [nil, 999, nil])
        #expect(await engine.pausesAtItemEnd == false)

        await engine.seek(toMs: 2_100)
        #expect(await engine.endTimesMs == [999, nil])
        #expect(await engine.pausesAtItemEnd)

        await engine.seek(toMs: 100)
        #expect(await engine.endTimesMs == [nil, 999, nil])
        #expect(await engine.pausesAtItemEnd == false)
        await engine.release()
    }

    @Test("A stop that moves, goes, or is left behind by the next book puts everything back")
    func putsEverythingBack() async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 0))

        await engine.setStop(atMs: 999)
        #expect(await engine.pausesAtItemEnd)
        await engine.setStop(atMs: 3_499)
        #expect(await engine.endTimesMs == [nil, 1_499])
        #expect(await engine.pausesAtItemEnd == false)
        await engine.setStop(atMs: nil)
        #expect(await engine.endTimesMs == [nil, nil])

        await engine.setStop(atMs: 999)
        try #require(await engine.load(segments: files, startPositionMs: 0))
        #expect(await engine.endTimesMs == [nil, nil])
        #expect(await engine.pausesAtItemEnd == false)
        await engine.release()
    }

    // MARK: - What happens there

    /// Inside a file, at the very end of one, and in the book's last file: none of them moves on or ends the book.
    @Test("The player pauses at the stop, in its file, and the book has not ended", arguments: [
        999, 1_999, 2_999, 3_999
    ] as [Int64])
    func stopsItself(stopMs: Int64) async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: stopMs - 499))
        await engine.setStop(atMs: stopMs)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }

        #expect(await engine.hasStoppedItself)
        #expect(await engine.currentSegmentIndex == Int(stopMs / 2_000))
        let elapsedMs = await engine.elapsedMs
        #expect(abs(elapsedMs - stopMs % 2_000) <= 50)
        // The notification follows the pause.
        try await Task.sleep(for: .milliseconds(200))
        #expect(await Self.ends(engine) == [.reachedStop(isAudioOver: false)])
    }

    @Test("A file far shorter than the book says ends at its own end, and says so")
    func shortFile() async throws {
        let files = try Self.files(1, statedMs: 10_000)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_500))
        await engine.setStop(atMs: 9_999)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }
        try await Task.sleep(for: .milliseconds(200))
        #expect(await Self.ends(engine) == [.reachedStop(isAudioOver: true)])
    }

    // MARK: - Going on from there

    @Test("After the pause at the stop, a move back and Play play up to it again")
    func startsOver() async throws {
        let files = try Self.files(1)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 500))
        await engine.setStop(atMs: 999)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }
        await engine.pause()
        await engine.seek(toMs: 999)

        await engine.seek(toMs: 100)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await (100..<900).contains(engine.elapsedMs) }
        #expect(await engine.player.rate > 0)
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }
        #expect(await engine.hasStoppedItself)
        await engine.release()
    }

    @Test(
        "A move away just as it stopped plays on from the new place",
        arguments: [999, 1_999] as [Int64], [100, 2_100] as [Int64])
    func movesAway(stopMs: Int64, toMs: Int64) async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: stopMs - 499))
        await engine.setStop(atMs: stopMs)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }

        await engine.seek(toMs: toMs)
        // Past the place it moved to and short of the stop, so only audio that plays on gets there.
        let playedOn = (toMs + 100)..<(toMs + 800)
        var isPlayingOn = false
        await awaitUntil(timeout: .seconds(10)) {
            isPlayingOn = await playedOn.contains(engine.positionMs)
            return isPlayingOn
        }
        #expect(isPlayingOn)
        await engine.release()
    }

    @Test("A stop that goes just as the player stopped there lets the book play to its end", arguments: [
        999, 1_999, 3_999
    ] as [Int64])
    func goesOnAsTheBook(stopMs: Int64) async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: stopMs - 499))
        await engine.setStop(atMs: stopMs)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }

        await engine.setStop(atMs: nil)
        #expect(await engine.player.rate > 0)
        await awaitUntil(timeout: .seconds(15)) { await engine.hasRunOut }
        try await Task.sleep(for: .milliseconds(200))
        #expect(await Self.ends(engine).filter { $0 == .ended }.count == 1)
    }

    @Test("Paused at the stop, the player stays silent when the stop goes")
    func staysPaused() async throws {
        let files = try Self.files(1)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 500))
        await engine.setStop(atMs: 999)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }
        await engine.pause()

        await engine.setStop(atMs: nil)
        #expect(await engine.player.rate == 0)
        await engine.release()
    }
}

private extension AudioEngine {
    /// Each queued file's own end within it, or nil where the file plays to its end.
    var endTimesMs: [Int64?] {
        queue.map { entry in
            let end = entry.item.forwardPlaybackEndTime
            return end.isNumeric ? end.convertScale(1000, method: .roundHalfAwayFromZero).value : nil
        }
    }

    var pausesAtItemEnd: Bool { player.actionAtItemEnd == .pause }

    /// Milliseconds into the current file.
    var elapsedMs: Int64 {
        let elapsed = player.currentTime()
        return elapsed.isNumeric ? elapsed.convertScale(1000, method: .roundHalfAwayFromZero).value : -1
    }

    var positionMs: Int64 { currentSegmentIndex.map { segments[$0].offsetMs + elapsedMs } ?? -1 }

    /// The queue played through its last file and let go of it.
    var hasRunOut: Bool { player.currentItem == nil }
}
