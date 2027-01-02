import AVFoundation
import Foundation
import Testing
@testable import ListenUp

@Suite("Decode recovery policy")
struct DecodeRecoveryTests {
    private let cannotDecode = PlaybackItemFailure(
        domain: AVFoundationErrorDomain, code: AVError.Code.decodeFailed.rawValue)

    private func recovery(startingAt positionMs: Int64) -> DecodeRecovery {
        var recovery = DecodeRecovery()
        recovery.begin(atMs: positionMs)
        return recovery
    }

    /// iOS 27's xHE-AAC decoder refuses to begin at some exact positions: each retry starts a little earlier.
    @Test func aRefusedStartNudgesBackOneThenTwoThenThreeSeconds() {
        var recovery = recovery(startingAt: 8_516_000)

        #expect(recovery.decide(cannotDecode, floorMs: 0) == .restart(atMs: 8_515_000))
        #expect(recovery.decide(cannotDecode, floorMs: 0) == .restart(atMs: 8_514_000))
        #expect(recovery.decide(cannotDecode, floorMs: 0) == .restart(atMs: 8_513_000))
    }

    /// Bounded: after the third nudge the start is reported as could-not-start, never retried forever.
    @Test func aFourthRefusalGivesUpWithTheDecodeDetail() {
        var recovery = recovery(startingAt: 8_516_000)
        for _ in DecodeRecovery.nudgesMs { _ = recovery.decide(cannotDecode, floorMs: 0) }

        #expect(recovery.decide(cannotDecode, floorMs: 0) == .giveUp(.couldNotStart(
            detail: "AVFoundationErrorDomain -11821 starting at 8516000 ms; 3 earlier starts also refused")))
    }

    /// A nudge never crosses into the previous file: it clamps at the segment's start.
    @Test func aNudgeClampsAtTheSegmentStart() {
        var recovery = recovery(startingAt: 61_500)

        #expect(recovery.decide(cannotDecode, floorMs: 60_000) == .restart(atMs: 60_500))
        #expect(recovery.decide(cannotDecode, floorMs: 60_000) == .restart(atMs: 60_000))
    }

    /// Once clamped there is nowhere earlier to go: retrying the same refused position would only fail again.
    @Test func aClampedPositionIsNeverRetriedTwice() {
        var recovery = recovery(startingAt: 60_500)

        #expect(recovery.decide(cannotDecode, floorMs: 60_000) == .restart(atMs: 60_000))
        #expect(recovery.decide(cannotDecode, floorMs: 60_000) == .giveUp(.couldNotStart(
            detail: "AVFoundationErrorDomain -11821 starting at 60500 ms; 1 earlier start also refused")))
    }

    /// A start refused at the very beginning of a file has no earlier position to try.
    @Test func aRefusalAtTheSegmentStartGivesUpAtOnce() {
        var recovery = recovery(startingAt: 0)

        #expect(recovery.decide(cannotDecode, floorMs: 0) == .giveUp(.couldNotStart(
            detail: "AVFoundationErrorDomain -11821 starting at 0 ms; 0 earlier starts also refused")))
    }

    /// Only the decoder's refusal is worth a nudge. Anything else is reported typed, as the item's status would be.
    @Test func aNonDecodeFailureIsReportedTypedWithoutANudge() {
        var recovery = recovery(startingAt: 8_516_000)
        let dropped = PlaybackItemFailure(domain: NSURLErrorDomain, code: NSURLErrorNetworkConnectionLost)

        #expect(recovery.decide(dropped, floorMs: 0) == .giveUp(.connectionLost(detail: "NSURLErrorDomain -1005")))
    }

    /// A new seek is a new start: the nudge budget resets to the new target.
    @Test func aNewSeekResetsTheNudges() {
        var recovery = recovery(startingAt: 8_516_000)
        for _ in DecodeRecovery.nudgesMs { _ = recovery.decide(cannotDecode, floorMs: 0) }

        recovery.begin(atMs: 755_000)

        #expect(recovery.decide(cannotDecode, floorMs: 0) == .restart(atMs: 754_000))
    }

    /// Playback that ran on from its start decoded it: a later failure is mid-play, so it restarts from the last
    /// good place, never from a seek target left far behind.
    @Test func aFailureAfterPlaybackAdvancedNudgesFromTheLastGoodPosition() {
        var recovery = recovery(startingAt: 10_000)
        recovery.observe(positionMs: 10_000, floorMs: 0)
        recovery.observe(positionMs: 10_500, floorMs: 0)
        recovery.observe(positionMs: 600_000, floorMs: 0)
        recovery.observe(positionMs: 600_250, floorMs: 0)

        #expect(recovery.decide(cannotDecode, floorMs: 0) == .restart(atMs: 599_250))
    }

    /// A book started again goes on from where it was: the start asked for until it has played on from it, then the last
    /// place it played through.
    @Test func itsPlaceIsTheStartAndThenTheLastGoodPosition() {
        var recovery = recovery(startingAt: 10_000)
        #expect(recovery.placeMs == 10_000)
        recovery.observe(positionMs: 10_250, floorMs: 0)
        #expect(recovery.placeMs == 10_000)
        recovery.observe(positionMs: 10_500, floorMs: 0)
        recovery.observe(positionMs: 600_000, floorMs: 0)
        #expect(recovery.placeMs == 600_000)
    }

    /// A tick from before a backward seek lands must not count as the new start having played on: that would
    /// restart the refused start from where the listener came from, skipping ahead.
    @Test func aStaleTickFromBeforeTheSeekDoesNotSettleIt() {
        var recovery = recovery(startingAt: 10_000)
        recovery.observe(positionMs: 40_000, floorMs: 0)

        #expect(recovery.decide(cannotDecode, floorMs: 0) == .restart(atMs: 9_000))
    }

    /// The budget is per start: a nudged start that then plays on gets a fresh budget for a later mid-play refusal.
    @Test func aRecoveredStartThatPlaysOnEarnsAFreshBudget() {
        var recovery = recovery(startingAt: 10_000)
        _ = recovery.decide(cannotDecode, floorMs: 0)
        _ = recovery.decide(cannotDecode, floorMs: 0)
        recovery.observe(positionMs: 8_000, floorMs: 0)
        recovery.observe(positionMs: 8_500, floorMs: 0)
        recovery.observe(positionMs: 20_000, floorMs: 0)

        #expect(recovery.decide(cannotDecode, floorMs: 0) == .restart(atMs: 19_000))
    }

    /// iOS 26's xHE-AAC decoder does not refuse a position it cannot begin at: it starts seconds later instead. The
    /// start lands on target, then the first sample once playing is 2.5 to 5 s past it, so it starts again earlier.
    @Test func aStartThatJumpsAheadOnceLandedNudgesBack() {
        var recovery = recovery(startingAt: 1_169_000)

        #expect(recovery.observe(positionMs: 1_169_000, floorMs: 0) == .report)
        #expect(recovery.observe(positionMs: 1_174_076, floorMs: 0) == .restart(atMs: 1_168_000))
    }

    /// A nudged start that also jumps ahead tries further back, from the same budget as a refusal.
    @Test func aNudgeThatAlsoJumpsAheadTriesFurtherBack() {
        var recovery = recovery(startingAt: 8_516_000)
        recovery.observe(positionMs: 8_516_000, floorMs: 0)

        #expect(recovery.observe(positionMs: 8_518_532, floorMs: 0) == .restart(atMs: 8_515_000))
        recovery.observe(positionMs: 8_515_000, floorMs: 0)
        #expect(recovery.observe(positionMs: 8_520_385, floorMs: 0) == .restart(atMs: 8_514_000))
        recovery.observe(positionMs: 8_514_000, floorMs: 0)
        #expect(recovery.observe(positionMs: 8_519_463, floorMs: 0) == .restart(atMs: 8_513_000))
    }

    /// The book does play from a late start, so once the nudges are spent it plays on from there: never a failure,
    /// and the late place is the last good one for a later mid-play refusal.
    @Test func aSkipPastEveryNudgePlaysOnFromWhereItLanded() {
        var recovery = recovery(startingAt: 30_000)
        recovery.observe(positionMs: 30_000, floorMs: 0)
        for nudge in DecodeRecovery.nudgesMs {
            #expect(recovery.observe(positionMs: 35_000, floorMs: 0) == .restart(atMs: 30_000 - nudge))
            recovery.observe(positionMs: 30_000 - nudge, floorMs: 0)
        }

        #expect(recovery.observe(positionMs: 32_000, floorMs: 0) == .report)
        recovery.observe(positionMs: 32_250, floorMs: 0)
        #expect(recovery.decide(cannotDecode, floorMs: 0) == .restart(atMs: 31_250))
    }

    /// The fastest legitimate first sample, 250 ms of playback at 3x, is ordinary progress, not a skip.
    @Test func aFirstSampleAtTripleSpeedIsNotASkip() {
        var recovery = recovery(startingAt: 1_000_000)
        recovery.observe(positionMs: 1_000_000, floorMs: 0)

        #expect(recovery.observe(positionMs: 1_000_750, floorMs: 0) == .report)
    }

    /// Once the start has played on, a later jump is a seek the engine was not told about, not a skip.
    @Test func aJumpAfterTheStartSettledIsNotASkip() {
        var recovery = recovery(startingAt: 1_000_000)
        recovery.observe(positionMs: 1_000_000, floorMs: 0)
        recovery.observe(positionMs: 1_000_500, floorMs: 0)

        #expect(recovery.observe(positionMs: 1_060_000, floorMs: 0) == .report)
    }

    /// A skip near the start of a file nudges no earlier than the file's first sample.
    @Test func aSkipNudgeClampsAtTheSegmentStart() {
        var recovery = recovery(startingAt: 60_500)
        recovery.observe(positionMs: 60_500, floorMs: 60_000)

        #expect(recovery.observe(positionMs: 65_000, floorMs: 60_000) == .restart(atMs: 60_000))
    }

    /// AVFoundation repeats a tick, so a sample from the skip can arrive after the engine has started again: held
    /// until the new start lands, never reported, so the listener never sees or saves a place they did not reach.
    @Test func samplesFromAnUndoneSkipAreHeldUntilTheNudgeLands() {
        var recovery = recovery(startingAt: 1_169_000)
        recovery.observe(positionMs: 1_169_000, floorMs: 0)
        #expect(recovery.observe(positionMs: 1_174_053, floorMs: 0) == .restart(atMs: 1_168_000))

        #expect(recovery.observe(positionMs: 1_174_053, floorMs: 0) == .hold)
        #expect(recovery.observe(positionMs: 1_168_000, floorMs: 0) == .report)
        #expect(recovery.observe(positionMs: 1_168_250, floorMs: 0) == .report)
    }

    /// A restart whose landing never shows is not allowed to freeze the reported place: the hold is bounded.
    @Test func theHoldEndsAfterASecondOfSamples() {
        var recovery = recovery(startingAt: 1_169_000)
        recovery.observe(positionMs: 1_169_000, floorMs: 0)
        recovery.observe(positionMs: 1_174_053, floorMs: 0)
        for tick in 1...DecodeRecovery.maxHeldSamples {
            #expect(recovery.observe(positionMs: 1_174_053 + Int64(tick) * 250, floorMs: 0) == .hold)
        }

        #expect(recovery.observe(positionMs: 1_175_303, floorMs: 0) == .report)
    }

    /// A new seek while a nudge is pending is the listener's own start: its samples are reported as usual.
    @Test func aNewSeekEndsTheHold() {
        var recovery = recovery(startingAt: 1_169_000)
        recovery.observe(positionMs: 1_169_000, floorMs: 0)
        recovery.observe(positionMs: 1_174_053, floorMs: 0)

        recovery.begin(atMs: 2_000_000)

        #expect(recovery.observe(positionMs: 1_174_250, floorMs: 0) == .report)
    }

    @Test func onlyAVFoundationCannotDecodeIsADecodeFailure() {
        #expect(cannotDecode.isDecodeFailure)
        #expect(!PlaybackItemFailure(
            domain: NSOSStatusErrorDomain, code: AVError.Code.decodeFailed.rawValue).isDecodeFailure)
        #expect(!PlaybackItemFailure(
            domain: AVFoundationErrorDomain, code: AVError.Code.fileFormatNotRecognized.rawValue).isDecodeFailure)
    }
}

/// The coordinator's side of #1815: the engine recovers a refused start out of sight, and reports one it cannot.
@Suite("Decode recovery in the player")
struct DecodeRecoveryPlayerTests {
    /// A start refused after a seek and recovered a second earlier is a brief stall, never a failure: the book
    /// buffers, then plays on from the nudged place.
    @Test func aRecoveredRefusalAfterASeekKeepsTheBookPlaying() async {
        let harness = PlayerHarness()
        await harness.loadAndStart()
        await awaitObservation { harness.coordinator.isPlaying }

        await harness.run(.seek(toMs: 30_000))
        harness.engine.emit(.statusChanged(.buffering))
        await awaitObservation { harness.coordinator.isBuffering }
        harness.engine.emit(.position(ms: 29_250, rate: 1.0))
        await awaitObservation { harness.coordinator.isPlaying }

        #expect(harness.facts.failures.isEmpty)
        #expect(harness.coordinator.engineBook != nil)
        #expect(harness.coordinator.bookPositionMs >= 29_250)
    }

    /// A refusal the nudges could not get past reaches the shared player as could-not-start, so it shows the error
    /// with a working Retry instead of a play button over silence.
    @Test func anExhaustedRefusalAfterASeekReportsCouldNotStart() async {
        let harness = PlayerHarness()
        await harness.loadAndStart()
        let detail = "AVFoundationErrorDomain -11821 starting at 30000 ms; 3 earlier starts also refused"

        await harness.run(.seek(toMs: 30_000))
        harness.engine.emit(.failed(.couldNotStart(detail: detail)))
        await awaitObservation { harness.coordinator.engineBook == nil }

        #expect(harness.facts.failures == [.couldNotStart(detail: detail)])
        #expect(!harness.coordinator.isPlaying)
    }
}
