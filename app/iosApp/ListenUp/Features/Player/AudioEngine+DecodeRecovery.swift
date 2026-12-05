import AVFoundation

/// How a start position fared once the seek to it landed.
nonisolated enum StartVerdict: Sendable {
    /// Playback ran past the position: the decoder began there.
    case decoded
    /// The item failed to play from there; AVFoundation has dropped it from the queue.
    case failed(PlaybackItemFailure)
    /// The book was unloaded while the verdict was pending.
    case abandoned
}

/// Recovery from an item that fails to play: AVFoundation posts `failedToPlayToEndTimeNotification` and drops the
/// item from the queue, but its `status` never becomes `.failed`, so without this the player sits on no item while
/// the UI says the book is playing (#1815). iOS 27's xHE-AAC decoder refuses to begin at certain exact positions;
/// starting slightly earlier gets past it, which `DecodeRecovery` decides. Anything it cannot recover is reported.
///
/// Split out of `AudioEngine.swift`; the stored state stays there because Swift extensions cannot declare it.
extension AudioEngine {
    /// How long `load` waits, after the resume seek lands, for playback to run past the position. A decoder that
    /// refuses the position fails within milliseconds; a start still unconfirmed by then is treated as started, and a
    /// later failure is recovered by `handleItemFailedToPlay` like any other.
    static let startVerdictTimeout: Duration = .seconds(2)
    /// How far past the start position playback must run before the start counts as decoded. Tiny, because the
    /// player runs muted until then and the listener would miss whatever it plays.
    static let decodedPastMs: Int64 = 20

    /// Observe `failedToPlayToEndTimeNotification`, the only signal that AVFoundation dropped an item mid-play.
    func observeFailedToPlay() {
        if let failedToPlayObserver {
            NotificationCenter.default.removeObserver(failedToPlayObserver)
        }
        failedToPlayObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.failedToPlayToEndTimeNotification,
            object: nil,
            queue: .main
        ) { [weak self] notification in
            guard let self, let item = notification.object as? AVPlayerItem else { return }
            let error = notification.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? NSError
            // Pass the identity and the error's domain and code, not the non-`Sendable` item or error.
            self.signalContinuation.yield(.itemFailedToPlay(ObjectIdentifier(item), PlaybackItemFailure(error)))
        }
    }

    /// An item failed to play. AVFoundation posts this twice for one failure, and an item from an earlier queue can
    /// still report: only an item in the live queue is acted on, and a rebuild takes the failed one out of it.
    func handleItemFailedToPlay(_ itemId: ObjectIdentifier, _ failure: PlaybackItemFailure) {
        guard let entry = queue.first(where: { ObjectIdentifier($0.item) == itemId }) else { return }
        Log.error("AVPlayerItem failed to play: \(failure.detail) in segment \(entry.segmentIndex)")
        if isLoading {
            settleStartVerdict(for: itemId, with: failure)
            return
        }
        let floorMs = segments[entry.segmentIndex].offsetMs
        switch decodeRecovery.decide(failure, floorMs: floorMs) {
        case .restart(let positionMs):
            Log.warning(
                "Decoder refused \(decodeRecovery.intendedMs) ms (\(failure.detail)); restarting at \(positionMs) ms")
            restart(atMs: positionMs)
        case .giveUp(let engineFailure):
            Log.error("Playback could not recover: \(engineFailure)")
            continuation.yield(.failed(engineFailure))
        }
    }

    /// During `load`, a failure answers the pending start verdict. One that lands before the verdict is armed is kept
    /// for it, and also ends a readiness wait: the item it was waiting on is gone.
    private func settleStartVerdict(for itemId: ObjectIdentifier, with failure: PlaybackItemFailure) {
        if let verdict = startVerdict, verdict.itemId == itemId {
            startVerdict = nil
            verdict.done(.failed(failure))
            return
        }
        pendingStartFailure = (itemId, failure)
        resumeReadyIfWaiting(false)
    }

    /// Rebuild the queue to start at `positionMs`, playing again if it was playing. The seek is deferred to the fresh
    /// item's `.readyToPlay`, as for any cross-segment seek.
    private func restart(atMs positionMs: Int64) {
        guard let index = SegmentMath.segmentIndex(forPositionMs: positionMs, in: segments) else { return }
        let wasPlaying = player.rate > 0
        let withinSegmentMs = max(0, positionMs - segments[index].offsetMs)
        pendingSeekWithinSegmentMs = withinSegmentMs > 0 ? withinSegmentMs : nil
        guard rebuildQueue(fromSegment: index) else { return }
        if wasPlaying { player.rate = rate }
    }

    /// Bring the freshly built queue to `positionMs` for `load`, confirming the decoder begins there and nudging
    /// earlier while it refuses. Returns `false` when the item never readies, the seek never lands, or every nudge is
    /// refused; the coordinator reports each as could-not-start. The player is prerolling muted throughout.
    func startDecoding(at positionMs: Int64) async -> Bool {
        decodeRecovery.begin(atMs: positionMs)
        var target = positionMs
        while true {
            guard await awaitCurrentItemReady() else {
                Log.error("load: item never reached ready (timeout/failed); aborting")
                return false
            }
            guard let index = currentSegmentIndex, let item = player.currentItem else { return false }
            let withinSegmentMs = max(0, target - segments[index].offsetMs)
            // At the very start of the file the preroll is already playing from there: nothing to seek or confirm.
            guard withinSegmentMs > 0 else { return true }
            switch await seekAndConfirmDecoding(item, toWithinSegmentMs: withinSegmentMs) {
            case nil, .abandoned?:
                return false
            case .decoded?:
                return true
            case .failed(let failure)?:
                switch decodeRecovery.decide(failure, floorMs: segments[index].offsetMs) {
                case .restart(let next):
                    Log.warning("load: decoder refused \(target) ms (\(failure.detail)); retrying at \(next) ms")
                    target = next
                    let nextIndex = SegmentMath.segmentIndex(forPositionMs: next, in: segments) ?? index
                    guard rebuildQueue(fromSegment: nextIndex) else { return false }
                    player.rate = rate
                case .giveUp(let engineFailure):
                    Log.error("load: start refused, giving up: \(engineFailure)")
                    return false
                }
            }
        }
    }

    /// Seek `item` precisely, then wait for playback to run past the position or for the item to fail there.
    /// `nil` when the seek never lands (bounded: AVFoundation can leave it pending forever). A verdict that does not
    /// arrive in `startVerdictTimeout` counts as decoded.
    private func seekAndConfirmDecoding(_ item: AVPlayerItem, toWithinSegmentMs withinMs: Int64) async -> StartVerdict? {
        let itemId = ObjectIdentifier(item)
        pendingStartFailure = nil
        let target = CMTime(value: withinMs, timescale: 1000)
        let landed = await awaitCompletion(within: Self.resumeSeekTimeout) { done in
            player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero, completionHandler: done)
        }
        guard landed != nil else {
            player.currentItem?.cancelPendingSeeks()
            Log.error("load: resume seek did not complete; aborting")
            return nil
        }
        // The failure can beat the verdict's arming: it was kept for this check.
        if let early = pendingStartFailure, early.itemId == itemId {
            pendingStartFailure = nil
            return .failed(early.failure)
        }
        let past = NSValue(time: CMTime(value: withinMs + Self.decodedPastMs, timescale: 1000))
        let verdict = await awaitCompletion(within: Self.startVerdictTimeout) {
            (done: @escaping @Sendable (StartVerdict) -> Void) in
            startVerdict = (itemId, done)
            startVerdictObserver = player.addBoundaryTimeObserver(forTimes: [past], queue: .main) { done(.decoded) }
        }
        endStartVerdict()
        return verdict ?? .decoded
    }

    /// Tear down the pending start verdict, if any. `abandon` answers a still-waiting `load` (on `unload`).
    func endStartVerdict(abandon: Bool = false) {
        if let startVerdictObserver {
            player.removeTimeObserver(startVerdictObserver)
            self.startVerdictObserver = nil
        }
        if abandon { startVerdict?.done(.abandoned) }
        startVerdict = nil
        pendingStartFailure = nil
    }
}
