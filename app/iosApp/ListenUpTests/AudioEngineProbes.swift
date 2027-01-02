import AVFoundation
@testable import ListenUp

/// What the tests of the real engine ask it and do to it.
extension AudioEngine {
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

    /// The files the engine has queued. Those before the one that plays stay listed until the queue is rebuilt.
    var queuedSegments: [Int] { queue.map(\.segmentIndex) }

    var firstQueuedItemId: ObjectIdentifier? { queue.first.map { ObjectIdentifier($0.item) } }

    /// For a failure's message: a player that stopped, one on the wrong file, one whose sound froze and one that lost its
    /// queue look alike else. A queue rebuilt without the first file, and no lifted stop, tell a rebuild from a dropped item.
    var whereItIs: String {
        let items = queue.map { entry in
            "\(entry.segmentIndex): status \(entry.item.status.rawValue), error \(entry.item.error?.localizedDescription ?? "none")"
        }
        return "file \(currentSegmentIndex.map(String.init) ?? "none") at \(elapsedMs) ms, rate \(player.rate), "
            + "timeControlStatus \(player.timeControlStatus.rawValue), "
            + "waiting for \(player.reasonForWaitingToPlay?.rawValue ?? "nothing"), holds \(player.items().count), "
            + "lifted stop \(liftedStopMs.map(String.init) ?? "none"), queued \(items)"
    }

    var playingItemId: ObjectIdentifier? { player.currentItem.map(ObjectIdentifier.init) }

    var liftedStopMs: Int64? { liftedStop?.stopMs }

    /// Pause the player as AVFoundation does at a stop, without anyone having asked for it.
    func fallSilent() { player.pause() }

    /// What `seek` notes of a move before AVFoundation has made it.
    func askForMove(toMs positionMs: Int64) { decodeRecovery.begin(atMs: positionMs) }

    var hasMoveLanded: Bool { decodeRecovery.hasLanded }

    /// Where the engine last set out to play from.
    var intendedMs: Int64 { decodeRecovery.intendedMs }

    /// Where it would start again.
    var placeMs: Int64 { decodeRecovery.placeMs }

    /// Whether it is about to look again at a queue it found empty.
    var isWatchingEmptyQueue: Bool { emptyQueueWatch.map { !$0.isCancelled } ?? false }

    /// The player holds nothing: the queue played through its last file, or was lost.
    var hasRunOut: Bool { player.currentItem == nil }

    /// Hand the engine the end of the file that plays while the player is still in it and about to leave it by itself.
    /// Whether it was: nothing happens otherwise.
    func endArrivesBeforeTheMove() -> Bool {
        guard let item = player.currentItem, currentSegmentIndex == 0, item.duration.isNumeric,
              CMTimeGetSeconds(item.duration - item.currentTime()) < 0.1, player.rate > 0, !pausesAtItemEnd
        else { return false }
        handle(.itemEnded(ObjectIdentifier(item), atStop: false))
        return true
    }

    /// The player leaves the files up to `index` by itself, as it does one that it can't play.
    func movesOn(past index: Int) {
        for _ in queue where (currentSegmentIndex ?? .max) <= index { player.advanceToNextItem() }
    }

    /// Move to another file, and have the item of the old queue report that it can play. Whether the seek still waits.
    func oldItemGetsReady(afterSeekToMs positionMs: Int64) -> Bool {
        guard let old = playingItemId else { return false }
        seek(toMs: positionMs)
        handle(.itemStatus(old, .readyToPlay, errorMessage: nil, failure: PlaybackItemFailure(nil)))
        return pendingSeekWithinSegmentMs != nil
    }

    /// Nobody watches the items any more. The player can be through with one before its status is watched.
    func looksAway() {
        currentItemObservation = nil
        statusObservation = nil
    }

    /// The failure of a file, arriving when the place in the one that plays by then has been sampled.
    func failureArrives(
        segment index: Int, byStatus: Bool,
        with failure: PlaybackItemFailure = PlaybackItemFailure(domain: AVFoundationErrorDomain, code: -11_800)
    ) {
        guard let item = queue.first(where: { $0.segmentIndex == index })?.item else { return }
        let itemId = ObjectIdentifier(item)
        handle(.periodicTick)
        handle(
            byStatus
                ? .itemStatus(itemId, .failed, errorMessage: nil, failure: failure)
                : .itemFailedToPlay(itemId, failure))
    }

    /// Take everything out of the player behind the engine's back.
    func loseQueue() { player.removeAllItems() }
}
