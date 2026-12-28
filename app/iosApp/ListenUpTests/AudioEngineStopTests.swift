import AVFoundation
import Foundation
import Testing
@testable import ListenUp

/// The real engine on silent files: only AVFoundation can say what happens at an end time.
@Suite("The engine stops by itself", .serialized)
struct AudioEngineStopTests {
    /// Silent files of two seconds each, one after the other. The book may say that they are longer, and the last one
    /// can be.
    private static func files(
        _ count: Int, statedMs: Int64 = 2_000, lastSeconds: AVAudioFrameCount = 2
    ) throws -> [ListenUp.AudioSegment] {
        try (0..<count).map { index in
            let seconds = index == count - 1 ? lastSeconds : 2
            let url = FileManager.default.temporaryDirectory.appending(path: "stop-\(UUID().uuidString).caf")
            let format = try #require(AVAudioFormat(standardFormatWithSampleRate: 44_100, channels: 1))
            let buffer = try #require(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 44_100 * seconds))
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

    /// Play until the player stops itself at `stopMs`, then pause it as the coordinator does.
    private static func play(_ engine: AudioEngine, toStopAtMs stopMs: Int64) async throws {
        await engine.setStop(atMs: stopMs)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }
        try #require(await engine.hasStoppedItself)
        // The end is reported right after the pause.
        try await Task.sleep(for: .milliseconds(200))
        await engine.pause()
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
        let whereItIs = await engine.whereItIs
        #expect(isPlayingOn, "\(whereItIs)")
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

    // MARK: - A stop that goes while its end is still on the way

    @Test("An end at a stop that has gone meanwhile doesn't end the book, which plays to its real end", arguments: [
        2_999, 3_999
    ] as [Int64])
    func lateEnd(stopMs: Int64) async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: stopMs - 499))
        await engine.setStop(atMs: stopMs)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }
        let ended = try #require(await engine.playingItemId)

        await engine.setStop(atMs: nil)
        await engine.handle(.itemEnded(ended, atStop: false))
        #expect(await engine.player.rate > 0)
        await awaitUntil(timeout: .seconds(15)) { await engine.hasRunOut }
        try await Task.sleep(for: .milliseconds(200))
        #expect(await Self.ends(engine).filter { $0 == .ended }.count == 1)
    }

    /// The player's rate can still read as playing when the stop goes, so nobody sets it going then.
    @Test("A player that falls silent only after the stop has gone plays on", arguments: [true, false])
    func lateSilence(isEndDelivered: Bool) async throws {
        let files = try Self.files(1)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 100))
        await engine.setStop(atMs: 999)
        await engine.play()
        await engine.setStop(atMs: nil)
        await engine.fallSilent()

        if isEndDelivered {
            let ended = try #require(await engine.playingItemId)
            await engine.handle(.itemEnded(ended, atStop: false))
        } else {
            await engine.seek(toMs: 300)
        }
        #expect(await engine.player.rate > 0)
        #expect(await Self.ends(engine).isEmpty)
    }

    @Test("A move still under way when the stop goes at a file's end is where the book plays on")
    func pendingMove() async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_500))
        await engine.setStop(atMs: 1_999)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }

        // Asked for and not landed: the player still stands at the end.
        await engine.askForMove(toMs: 300)
        await engine.setStop(atMs: nil)
        var isPlayingOn = false
        await awaitUntil(timeout: .seconds(10)) {
            isPlayingOn = await (400..<1_800).contains(engine.positionMs)
            return isPlayingOn
        }
        let whereItIs = await engine.whereItIs
        #expect(isPlayingOn, "\(whereItIs)")
        await engine.release()
    }

    @Test("Such an end after a pause neither ends the book nor starts it")
    func lateEndWhilePaused() async throws {
        let files = try Self.files(1)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 100))
        await engine.setStop(atMs: 499)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasStoppedItself }
        await engine.pause()
        await engine.setStop(atMs: nil)

        let ended = try #require(await engine.playingItemId)
        await engine.handle(.itemEnded(ended, atStop: false))
        #expect(await engine.player.rate == 0)
        #expect(await Self.ends(engine).contains(.ended) == false)
    }

    @Test("Once the book has played past the old stop, its next end is its own")
    func forgetsTheStop() async throws {
        let files = try Self.files(1)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 100))
        await engine.setStop(atMs: 499)
        #expect(await engine.liftedStopMs == nil)
        await engine.setStop(atMs: nil)
        #expect(await engine.liftedStopMs == 499)

        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.liftedStopMs == nil }
        #expect(await engine.liftedStopMs == nil)
        await awaitUntil(timeout: .seconds(10)) { await engine.hasRunOut }
        try await Task.sleep(for: .milliseconds(200))
        #expect(await Self.ends(engine) == [.ended])
    }

    @Test("An ordinary book's end counts wherever its file ends, even far from where the file says")
    func ordinaryEnd() async throws {
        let files = try Self.files(1)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 100))
        await engine.setStop(atMs: nil)
        await engine.play()
        #expect(await engine.liftedStopMs == nil)

        let ended = try #require(await engine.playingItemId)
        await engine.handle(.itemEnded(ended, atStop: false))
        #expect(await Self.ends(engine) == [.ended])
    }
}

// MARK: - Going on as the book after a pause at the stop

extension AudioEngineStopTests {
    /// Whether the stop goes before the move and Play, or only after both.
    ///
    /// The next file has to be there and playing, and still be a moment later. How far it has got is not asked: on a
    /// busy CI Mac the simulator's sound can freeze as a file starts, and then no place in it is ever reached.
    @Test(
        "Going on from a part that ended with its file plays the next file, whatever length the book gives the first",
        arguments: [2_000, 2_050] as [Int64], [true, false])
    func keepsPlaying(statedMs: Int64, stopGoesFirst: Bool) async throws {
        let files = try Self.files(2, statedMs: statedMs, lastSeconds: 30)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_500))
        try await Self.play(engine, toStopAtMs: statedMs - 1)

        if stopGoesFirst { await engine.setStop(atMs: nil) }
        await engine.seek(toMs: statedMs - 1)
        await engine.play()
        if !stopGoesFirst { await engine.setStop(atMs: nil) }

        await awaitUntil(timeout: .seconds(10)) { await engine.isPlaying(segment: 1) }
        try await Task.sleep(for: .milliseconds(300))
        let whereItIs = await engine.whereItIs
        #expect(await engine.isPlaying(segment: 1), "\(whereItIs)")
        #expect(await Self.ends(engine).contains(.ended) == false)
    }

    /// A player that leaves the file by itself does so on a thread of its own, and can take the next file out of a queue
    /// that Play has just rebuilt: nothing is left to play.
    @Test("Paused where a part's file ran out, the player stays in it until Play", arguments: [2_000, 2_050] as [Int64])
    func staysInTheFileUntilPlay(statedMs: Int64) async throws {
        let files = try Self.files(2, statedMs: statedMs)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_500))
        try await Self.play(engine, toStopAtMs: statedMs - 1)

        await engine.setStop(atMs: nil)
        #expect(await engine.pausesAtItemEnd)
        await engine.seek(toMs: statedMs - 1)
        var hasLeft = false
        await awaitUntil(timeout: .seconds(1)) {
            hasLeft = await engine.currentSegmentIndex != 0
            return hasLeft
        }
        #expect(!hasLeft)

        await engine.play()
        #expect(await engine.pausesAtItemEnd == false)
        await engine.release()
    }

    @Test("Another book started from there is whole: the player stays in the old file until the new queue is there")
    func anotherBookStartsWhole() async throws {
        let (old, new) = try (Self.files(2), Self.files(2))
        defer { Self.remove(old + new) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: old, startPositionMs: 1_500))
        try await Self.play(engine, toStopAtMs: 1_999)

        await engine.dropStop()
        #expect(await engine.pausesAtItemEnd)

        try #require(await engine.load(segments: new, startPositionMs: 500))
        #expect(await engine.pausesAtItemEnd == false)
        #expect(await engine.currentSegmentIndex == 0)
        await engine.release()
    }

    /// How far it has got in the next file is not asked, for the simulator's sound can freeze as a file starts.
    @Test("Moved back into that file, the book plays through its end into the next")
    func movesBackAndPlaysThrough() async throws {
        let files = try Self.files(2, lastSeconds: 30)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 1_500))
        try await Self.play(engine, toStopAtMs: 1_999)

        await engine.setStop(atMs: nil)
        await engine.seek(toMs: 1_000)
        await awaitUntil(timeout: .seconds(10)) { await engine.hasMoveLanded }
        #expect(await engine.hasMoveLanded)
        await engine.play()
        #expect(await engine.pausesAtItemEnd == false)
        await awaitUntil(timeout: .seconds(10)) { await engine.isPlaying(segment: 1) }
        try await Task.sleep(for: .milliseconds(300))
        let whereItIs = await engine.whereItIs
        #expect(await engine.isPlaying(segment: 1), "\(whereItIs)")
        #expect(await Self.ends(engine).contains(.ended) == false)
    }

    @Test("Going on from the end of the book's last part ends the book, once")
    func keepsPlayingAtTheBooksEnd() async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 3_500))
        try await Self.play(engine, toStopAtMs: 3_999)

        await engine.setStop(atMs: nil)
        await engine.seek(toMs: 3_999)
        await engine.play()
        await awaitUntil(timeout: .seconds(10)) { await engine.hasRunOut }
        try await Task.sleep(for: .milliseconds(200))
        #expect(await Self.ends(engine).filter { $0 == .ended }.count == 1)
    }

    @Test("A book that went on from its last part still finishes")
    func lastPartGoesOnAndFinishes() async throws {
        let files = try Self.files(2)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 3_000))
        await engine.setStop(atMs: 3_999)
        await engine.play()
        await engine.setStop(atMs: nil)
        #expect(await engine.liftedStopMs == 3_999)

        await awaitUntil(timeout: .seconds(10)) { await engine.hasRunOut }
        try await Task.sleep(for: .milliseconds(200))
        #expect(await Self.ends(engine).filter { $0 == .ended }.count == 1)
    }

    /// The end arrives while the queue still holds the item, far from where either the book or the file says it is.
    @Test("Nor does a wrong length keep such a book from finishing")
    func lastPartFinishesDespiteAWrongLength() async throws {
        let files = try Self.files(1, statedMs: 10_000)
        defer { Self.remove(files) }
        let engine = AudioEngine()
        try #require(await engine.load(segments: files, startPositionMs: 100))
        await engine.setStop(atMs: 9_999)
        await engine.play()
        await engine.setStop(atMs: nil)

        let ended = try #require(await engine.playingItemId)
        await engine.handle(.itemEnded(ended, atStop: false))
        #expect(await Self.ends(engine) == [.ended])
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

    /// The file is the current one and AVFoundation says that it plays.
    func isPlaying(segment index: Int) -> Bool {
        currentSegmentIndex == index && player.timeControlStatus == .playing
    }

    /// For a failure's message: a player that stopped, one on the wrong file and one whose sound froze look alike else.
    var whereItIs: String {
        "file \(currentSegmentIndex.map(String.init) ?? "none") at \(elapsedMs) ms, rate \(player.rate), "
            + "timeControlStatus \(player.timeControlStatus.rawValue)"
    }

    var playingItemId: ObjectIdentifier? { player.currentItem.map(ObjectIdentifier.init) }

    var liftedStopMs: Int64? { liftedStop?.stopMs }

    /// Pause the player as AVFoundation does at a stop, without anyone having asked for it.
    func fallSilent() { player.pause() }

    /// What `seek` notes of a move before AVFoundation has made it.
    func askForMove(toMs positionMs: Int64) { decodeRecovery.begin(atMs: positionMs) }

    var hasMoveLanded: Bool { decodeRecovery.hasLanded }

    /// The queue played through its last file and let go of it.
    var hasRunOut: Bool { player.currentItem == nil }
}
