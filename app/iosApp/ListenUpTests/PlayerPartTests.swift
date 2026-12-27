import ListenupContract
import Testing
@testable import ListenUp
@preconcurrency import Shared

private let book = "tales"
private let bookMs: Int64 = 600_000

private func part(
    _ name: String = "The Snow Queen", from startMs: Int64 = 60_000, to endMs: Int64 = 240_000
) -> PlayingPart {
    PlayingPart(
        entryId: ReadingOrderEntryId(value: name), bookId: BookId(value: book), name: name,
        startMs: startMs, endMs: endMs, bookDurationMs: bookMs, chosenAtMs: 0)
}

private func chapter(_ number: Int, startMs: Int64, durationMs: Int64) -> Chapter {
    Chapter(
        id: "c\(number)", title: "Chapter \(number)", duration: durationMs, startTime: startMs,
        partTitle: nil, bookTitle: nil, partOpening: .automatic)
}

/// The part spans the second and third of four chapters.
private let chapters = [
    chapter(1, startMs: 0, durationMs: 60_000),
    chapter(2, startMs: 60_000, durationMs: 90_000),
    chapter(3, startMs: 150_000, durationMs: 90_000),
    chapter(4, startMs: 240_000, durationMs: 360_000)
]

extension PlayerHarness {
    /// Play `held` from `positionMs`, or with nil the book itself, and wait until it plays there.
    fileprivate func plays(_ held: PlayingPart?, at positionMs: Int64) async {
        heldParts.part = held
        await loadAndStart(
            book, .fixture(resumePositionMs: positionMs, durationMs: bookMs, chapters: chapters))
        await awaitObservation { coordinator.isPlaying }
    }
}

@Suite("A part of a book stops at its end")
struct PartEndTests {
    @Test("The engine is told where to stop before it plays")
    func stopIsSetBeforePlay() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 60_000)
        #expect(await harness.engine.stopMs == 239_999)
        #expect(await harness.engine.commandLog == ["load", "stop", "play"])
    }

    @Test("Reaching the stop pauses, reports the pause at the end and rests there")
    func reachingTheStop() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 239_000)
        harness.engine.emit(.reachedStop(isAudioOver: false))
        await harness.engine.waitUntilSeeked()

        #expect(harness.coordinator.enginePhase == .paused)
        #expect(harness.progress.pausedCalls.map(\.1) == [239_999])
        #expect(harness.progress.finished.isEmpty)
        #expect(harness.facts.positions.last == 239_999)
        #expect(harness.coordinator.bookPositionMs == 239_999)
        #expect(await harness.engine.commandLog == ["load", "stop", "play", "pause", "seek"])
        #expect(await harness.engine.lastSeekMs == 239_999)
    }

    @Test("Resting at the end, it stays there whatever the player samples")
    func restsAtTheEnd() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 239_000)
        harness.engine.emit(.reachedStop(isAudioOver: true))
        await harness.engine.waitUntilSeeked()
        harness.engine.emit(.position(ms: 239_940, rate: 0))
        harness.engine.emit(.position(ms: 240_030, rate: 0))
        harness.engine.emit(.volumeBoostAvailable(false))
        await awaitObservation { !harness.coordinator.isVolumeBoostAvailable }

        #expect(harness.coordinator.bookPositionMs == 239_999)
        #expect(harness.facts.positions.last == 239_999)
    }

    @Test("A position past the end stops it too, and is told to nobody")
    func missedStop() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 239_000)
        harness.engine.emit(.position(ms: 240_250, rate: 1))
        await harness.engine.waitUntilSeeked()

        #expect(harness.coordinator.enginePhase == .paused)
        #expect(harness.facts.positions.allSatisfy { $0 <= 239_999 })
        #expect(harness.progress.pausedCalls.map(\.1) == [239_999])
    }

    @Test("A stop reported after the listener moved away plays on from the new place")
    func lateStop() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 100_000)
        harness.engine.emit(.reachedStop(isAudioOver: false))
        harness.engine.emit(.position(ms: 100_250, rate: 0))
        await awaitObservation { harness.coordinator.bookPositionMs == 100_250 }
        // The engine may have stopped at the end before the move landed.
        await harness.engine.waitForPlayCount(2)

        #expect(harness.coordinator.isPlaying)
        #expect(await harness.engine.didPause == false)
    }

    @Test("Samples of the end that come right after Play started the part over don't stop it")
    func oldSamplesAfterPlay() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 239_000)
        harness.engine.emit(.reachedStop(isAudioOver: false))
        await harness.engine.waitUntilSeeked()
        await harness.coordinator.perform(.play)

        harness.engine.emit(.position(ms: 239_999, rate: 1))
        harness.engine.emit(.position(ms: 239_999, rate: 1))
        harness.engine.emit(.volumeBoostAvailable(false))
        await awaitObservation { !harness.coordinator.isVolumeBoostAvailable }
        // The new stop is set in its turn, after whatever the samples asked for.
        harness.heldParts.part = part("The Nightingale", to: 250_000)
        await harness.engine.waitForStop(atMs: 249_999)

        #expect(harness.coordinator.isPlaying)
        #expect(harness.coordinator.bookPositionMs < 100_000)
        #expect(await harness.engine.commandLog.filter { $0 == "pause" }.count == 1)
    }

    @Test("A sample of the end that comes after a paused move back leaves the new place alone")
    func oldSampleAfterPausedMove() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 239_000)
        harness.engine.emit(.reachedStop(isAudioOver: false))
        await harness.engine.waitUntilSeeked()
        await harness.run(.seek(toMs: 100_000))

        harness.engine.emit(.position(ms: 239_999, rate: 0))
        harness.engine.emit(.volumeBoostAvailable(false))
        await awaitObservation { !harness.coordinator.isVolumeBoostAvailable }

        #expect(harness.coordinator.bookPositionMs == 100_000)
        #expect(harness.facts.positions.last == 100_000)
    }

    @Test("The last part of a book rests at its end when the audio runs out, and doesn't finish the book")
    func lastPart() async {
        let harness = PlayerHarness()
        await harness.plays(part(from: 240_000, to: bookMs), at: 599_000)
        harness.engine.emit(.ended)
        await harness.engine.waitUntilSeeked()

        #expect(harness.coordinator.enginePhase == .paused)
        #expect(harness.progress.finished.isEmpty)
        #expect(harness.progress.pausedCalls.map(\.1) == [599_999])
    }

    @Test("A stream that breaks in the book's last second ends its last part, without an error")
    func breaksInTheLastSecond() async {
        let harness = PlayerHarness()
        await harness.plays(part(from: 240_000, to: bookMs), at: 599_500)
        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await harness.engine.waitUntilPaused()

        #expect(harness.facts.failures.isEmpty)
        #expect(harness.progress.finished.map(\.positionMs).allSatisfy { $0 >= 599_500 })
        #expect(harness.progress.finished.count == 1)
        #expect(harness.coordinator.enginePhase == .paused)
        #expect(harness.coordinator.bookPositionMs == 599_999)
    }

    @Test("Earlier than that it is an error, as in any book")
    func breaksEarlier() async {
        let harness = PlayerHarness()
        await harness.plays(part(from: 240_000, to: bookMs), at: 500_000)
        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await awaitObservation { harness.coordinator.engineBook == nil }
        #expect(harness.facts.failures == [.connectionLost(detail: nil)])
    }

    @Test("Going on as the book itself takes the stop away, and as another part moves it")
    func goesOnAsSomethingElse() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 100_000)
        harness.heldParts.part = part("The Nightingale", from: 60_000, to: 300_000)
        await harness.engine.waitForStop(atMs: 299_999)
        harness.heldParts.part = nil
        await awaitUntil { await harness.engine.stopMs == nil }
        #expect(await harness.engine.stopMs == nil)
        #expect(harness.coordinator.isPlaying)
    }
}

@Suite("Remote commands stay inside a part")
struct PartRemoteTests {
    @Test("A skip past the end stops at it")
    func skipPastTheEnd() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 235_000)
        await harness.coordinator.perform(.skipForward)
        #expect(harness.coordinator.enginePhase == .paused)
        #expect(await harness.engine.lastSeekMs == 239_999)
    }

    @Test("A skip back before the start goes to the start and plays on")
    func skipBeforeTheStart() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 62_000)
        await harness.coordinator.perform(.skipBackward)
        #expect(await harness.engine.lastSeekMs == 60_000)
        #expect(harness.coordinator.isPlaying)
    }

    @Test("Next track goes to the next chapter of the part, then to its end, then nowhere")
    func nextTrack() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 100_000)
        #expect(harness.coordinator.remoteNextTrack())
        await harness.progress.waitForSeek(bookId: book, afterMs: 150_000)
        #expect(harness.coordinator.remoteNextTrack())
        await harness.progress.waitForSeek(bookId: book, afterMs: 239_999)
        #expect(harness.coordinator.enginePhase == .paused)
        #expect(!harness.coordinator.remoteNextTrack())
    }

    @Test("Play at the end of a part starts it over")
    func playAtTheEnd() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 239_000)
        harness.engine.emit(.reachedStop(isAudioOver: false))
        await harness.engine.waitUntilSeeked()

        await harness.coordinator.perform(.play)
        #expect(await harness.engine.lastSeekMs == 60_000)
        #expect(await harness.engine.commandLog.suffix(3) == ["seek", "activate", "play"])
        #expect(harness.progress.startedCalls.last?.1 == 60_000)
    }

    @Test("So does a headset's Play when the part's file ran out short of the length the book gives it")
    func playAtTheEndOfAShortFile() async {
        let harness = PlayerHarness()
        await harness.plays(part(), at: 237_500)
        harness.engine.emit(.reachedStop(isAudioOver: true))
        await harness.engine.waitUntilSeeked()
        // Where the player really stands.
        harness.engine.emit(.position(ms: 238_000, rate: 0))
        harness.engine.emit(.volumeBoostAvailable(false))
        await awaitObservation { !harness.coordinator.isVolumeBoostAvailable }

        await harness.coordinator.perform(.togglePlayPause)
        #expect(await harness.engine.lastSeekMs == 60_000)
        #expect(harness.progress.startedCalls.last?.1 == 60_000)
    }

    @Test("A skip past the end while the part loads leaves it there, paused")
    func skipWhileLoading() async {
        let harness = PlayerHarness()
        await harness.engine.setBlockLoad(true)
        harness.heldParts.part = part()
        await harness.run(.load(
            bookId: book, prepared: .fixture(resumePositionMs: 235_000, durationMs: bookMs, chapters: chapters)))
        await harness.engine.waitForLoadEntered()
        await harness.coordinator.perform(.skipForward)
        await harness.engine.releaseLoad()
        await awaitObservation { harness.coordinator.enginePhase == .paused }
        #expect(await harness.engine.playCount == 0)
        #expect(await harness.engine.lastSeekMs == 239_999)
    }
}

@Suite("The coordinator takes a load's audio once the old audio's place is reported")
struct AudioHandOverTests {
    @Test("The outgoing audio's pause comes first")
    func pauseBeforeTaking() async {
        let harness = PlayerHarness()
        await harness.loadAndStart(book, .fixture(resumePositionMs: 100_000, durationMs: bookMs, audioId: 1))
        await awaitObservation { harness.coordinator.isPlaying }
        var pausesByThen = -1
        harness.facts.onAudioTaken = { _ in pausesByThen = harness.progress.pausedCalls.count }

        await harness.run(.load(bookId: book, prepared: .fixture(durationMs: bookMs, audioId: 2)))
        #expect(pausesByThen == 1)
        #expect(harness.facts.audioTaken == [1, 2])
    }

    @Test("A load without any audio is taken too, so nothing goes on under the old name")
    func emptyLoad() async {
        let harness = PlayerHarness()
        await harness.run(.load(
            bookId: book, prepared: .fixture(durationMs: bookMs, localPath: nil, streamingUrl: "", audioId: 7)))
        #expect(harness.facts.audioTaken == [7])
    }
}

/// What parts must not change: the book itself, played as ever.
@Suite("An ordinary book plays as it did before parts")
struct OrdinaryBookTests {
    @Test("It has no stop, and its engine sees nothing of parts")
    func noStop() async {
        let harness = PlayerHarness()
        await harness.plays(nil, at: 100_000)
        #expect(await harness.engine.stopMs == nil)
        #expect(await harness.engine.commandLog == ["load", "play"])
    }

    @Test("Its end finishes it")
    func end() async {
        let harness = PlayerHarness()
        await harness.plays(nil, at: 599_000)
        harness.engine.emit(.ended)
        await awaitObservation { harness.coordinator.enginePhase == .ended }
        #expect(harness.progress.finished.count == 1)
        #expect(await harness.engine.didPause == false)
        #expect(await harness.engine.lastSeekMs == nil)
    }

    @Test("A skip past any chapter plays on, and the last chapter has no next track")
    func moves() async {
        let harness = PlayerHarness()
        await harness.plays(nil, at: 235_000)
        await harness.coordinator.perform(.skipForward)
        #expect(await harness.engine.lastSeekMs.map { $0 > 240_000 } == true)
        #expect(harness.coordinator.isPlaying)
        #expect(!harness.coordinator.remoteNextTrack())
    }

    @Test("A stream that breaks in its last second is an error, as it was")
    func breaksInTheLastSecond() async {
        let harness = PlayerHarness()
        await harness.plays(nil, at: 599_500)
        harness.engine.emit(.failed(.connectionLost(detail: nil)))
        await awaitObservation { harness.coordinator.engineBook == nil }
        #expect(harness.facts.failures.count == 1)
    }

    @Test("Another book's part doesn't stop it")
    func anotherBooksPart() async {
        let harness = PlayerHarness()
        harness.heldParts.part = part()
        await harness.loadAndStart("other", .fixture(resumePositionMs: 239_000, durationMs: bookMs))
        #expect(await harness.engine.stopMs == nil)
    }
}
