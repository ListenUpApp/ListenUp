import AVFoundation

/// How a start position fared once the seek to it landed.
nonisolated enum StartVerdict: Sendable {
    /// The decoder did not refuse the position within `startRefusalWindow`.
    case decoded
    /// The item failed to play from there; AVFoundation has dropped it from the queue.
    case failed(PlaybackItemFailure)
    /// The book was unloaded while the verdict was pending.
    case abandoned
}

/// What an empty queue means while audio is asked for.
nonisolated enum EmptyQueue: Sendable {
    /// The player has lost what it should play.
    case fault
    /// It has, and was already started again once since the last load or move.
    case faultAgain
    /// Nothing is left of the book.
    case bookEnded
}

/// Recovery from an item that fails to play: AVFoundation posts `failedToPlayToEndTimeNotification` and drops the
/// item from the queue, but its `status` never becomes `.failed`, so without this the player sits on no item while
/// the UI says the book is playing (#1815). iOS 27's xHE-AAC decoder refuses to begin at certain exact positions;
/// starting slightly earlier gets past it, which `DecodeRecovery` decides. Anything it cannot recover is reported.
///
/// iOS 26's decoder does not refuse those positions: it begins 2.5 to 5 s past them, so a resume or seek silently
/// skips part of the book. `isListenerPosition` catches that from the position samples and nudges the same way.
///
/// Split out of `AudioEngine.swift`; the stored state stays there because Swift extensions cannot declare it.
extension AudioEngine {
    /// How long `load` gives the decoder, after the resume seek lands, to refuse the position. A refusal arrives
    /// within milliseconds (about 10 ms on iOS 27); a start not refused by then is treated as started, and a later
    /// failure is recovered by `handleItemFailedToPlay` like any other.
    static let startRefusalWindow: Duration = .milliseconds(250)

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
        Log.error(
            "AVPlayerItem failed to play: \(failure.logDescription) in segment \(entry.segmentIndex), "
                + "output \(AudioOutput.current)")
        noteMediaServicesReset(in: failure)
        if isLoading {
            settleStartVerdict(for: itemId, with: failure)
            return
        }
        if restartWithoutGainStage(after: failure) { return }
        let floorMs = segments[entry.segmentIndex].offsetMs
        let placeMs = placeWhereItFailed(segment: entry.segmentIndex)
        // The player has gone on to another file: what was sampled there is no place to start again from.
        if placeMs != decodeRecovery.placeMs { decodeRecovery.begin(atMs: placeMs) }
        switch decodeRecovery.decide(failure, floorMs: floorMs) {
        case .restart(let positionMs):
            Log.warning(
                "Decoder refused \(decodeRecovery.intendedMs) ms (\(failure.detail)); restarting at \(positionMs) ms")
            restart(atMs: positionMs)
        case .giveUp(let engineFailure):
            Log.error("Playback could not recover: \(engineFailure)")
            giveUp(engineFailure, atMs: placeMs)
        }
    }

    /// Where the listener was when a file failed: in that file. AVFoundation goes on with the next one by itself, and may
    /// have played some of it before the failure arrives.
    func placeWhereItFailed(segment index: Int) -> Int64 {
        let segment = segments[index]
        let placeMs = decodeRecovery.placeMs
        if (segment.offsetMs..<segment.endOffsetMs).contains(placeMs) { return placeMs }
        return lastPlacesMs[index] ?? segment.offsetMs
    }

    /// Report that the book can't play on. Silence comes first, as the player may have a next file to go on with, then
    /// the place: the coordinator's clock ran on meanwhile, and it saves where that stands when the failure arrives.
    func giveUp(_ failure: EngineFailure, atMs placeMs: Int64) {
        pause()
        continuation.yield(.position(ms: placeMs, rate: 0))
        continuation.yield(.failed(failure))
    }

    /// During `load`, a failure answers the pending start verdict. One that lands before the verdict is armed is kept
    /// for it, and also ends a readiness wait: the item it was waiting on is gone.
    func settleStartVerdict(for itemId: ObjectIdentifier, with failure: PlaybackItemFailure) {
        if let verdict = startVerdict, verdict.itemId == itemId {
            startVerdict = nil
            verdict.done(.failed(failure))
            return
        }
        pendingStartFailure = (itemId, failure)
        resumeReadyIfWaiting(false)
    }

    /// Whether `positionMs`, a fresh position sample, is the listener's place. When it shows the decoder skipped past
    /// the start instead of beginning there, start again earlier; samples from that skip are held until the new start
    /// lands, so a place the listener never reached is never shown or saved.
    func isListenerPosition(_ positionMs: Int64) -> Bool {
        let intendedIndex = SegmentMath.segmentIndex(forPositionMs: decodeRecovery.intendedMs, in: segments)
        let floorMs = intendedIndex.map { segments[$0].offsetMs } ?? 0
        let restartMs: Int64
        switch decodeRecovery.observe(positionMs: positionMs, floorMs: floorMs) {
        case .report: return true
        case .hold: return false
        case .restart(let atMs): restartMs = atMs
        }
        Log.warning(
            "Decoder skipped from \(decodeRecovery.intendedMs) ms to \(positionMs) ms; restarting at \(restartMs) ms")
        guard let index = SegmentMath.segmentIndex(forPositionMs: restartMs, in: segments) else { return false }
        if index == currentSegmentIndex {
            // The item is still playing, unlike a refused one: an exact seek within it is all it takes.
            let withinSegmentMs = max(0, restartMs - segments[index].offsetMs)
            let target = CMTime(value: withinSegmentMs, timescale: 1000)
            player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero)
        } else {
            restart(atMs: restartMs)
        }
        return false
    }

    /// Rebuild the queue to start at `positionMs`, playing if it was playing unless `playing` says otherwise. The seek
    /// is deferred to the fresh item's `.readyToPlay`, as for any cross-segment seek.
    func restart(atMs positionMs: Int64, playing: Bool? = nil) {
        guard let index = SegmentMath.segmentIndex(forPositionMs: positionMs, in: segments) else { return }
        let wasPlaying = playing ?? (player.rate > 0)
        let withinSegmentMs = max(0, positionMs - segments[index].offsetMs)
        pendingSeekWithinSegmentMs = withinSegmentMs > 0 ? withinSegmentMs : nil
        guard rebuildQueue(fromSegment: index) else { return }
        if wasPlaying { player.rate = rate }
    }

    /// Bring the freshly built queue to `positionMs` for `load`, confirming the decoder begins there and nudging
    /// earlier while it refuses. Returns `false` when the item never readies, the seek never lands, or every nudge is
    /// refused; the coordinator reports each as could-not-start. The player stays muted throughout.
    func startDecoding(at positionMs: Int64) async -> Bool {
        decodeRecovery.begin(atMs: positionMs)
        var target = positionMs
        while true {
            guard await awaitCurrentItemReady() else {
                if prerollWithoutGainStage(after: readinessFailure(), at: target) { continue }
                Log.error("load: item never reached ready (timeout/failed); aborting")
                return false
            }
            guard let index = currentSegmentIndex, let item = player.currentItem else { return false }
            let withinSegmentMs = max(0, target - segments[index].offsetMs)
            switch await seekAndConfirmDecoding(item, toWithinSegmentMs: withinSegmentMs) {
            case nil, .abandoned?:
                return false
            case .decoded?:
                // The player leaves a file it can't play by itself, and is then ready to play the next.
                return currentSegmentIndex == SegmentMath.segmentIndex(forPositionMs: target, in: segments) ?? 0
            case .failed(let failure)?:
                switch decodeRecovery.decide(failure, floorMs: segments[index].offsetMs) {
                case .restart(let next):
                    Log.warning("load: decoder refused \(target) ms (\(failure.detail)); retrying at \(next) ms")
                    target = next
                    let nextIndex = SegmentMath.segmentIndex(forPositionMs: next, in: segments) ?? index
                    guard rebuildQueue(fromSegment: nextIndex) else { return false }
                    player.rate = rate
                case .giveUp(let engineFailure):
                    if prerollWithoutGainStage(after: failure, at: target) { continue }
                    Log.error("load: start refused, giving up: \(engineFailure)")
                    return false
                }
            }
        }
    }

    /// Seek `item` precisely, pause, then give the decoder `startRefusalWindow` to refuse the position. `nil` when the
    /// seek never lands (bounded: AVFoundation can leave it pending forever).
    ///
    /// Paused, not left prerolling while it waits, so no audio plays before the caller's `play()`; the refusal arrives
    /// paused all the same. Where iOS 26 begins past the place instead, that shows once playing, and
    /// `isListenerPosition` answers it.
    private func seekAndConfirmDecoding(
        _ item: AVPlayerItem, toWithinSegmentMs withinMs: Int64
    ) async -> StartVerdict? {
        let itemId = ObjectIdentifier(item)
        // The item can fail between becoming ready and this point. AVFoundation has then dropped it, and reports
        // nothing more: missing it here leaves the book "loading" with no audio coming.
        if let failure = takeStartFailure(of: itemId) { return .failed(failure) }
        // At the very start of the file the preroll is already playing from there: nothing to seek or confirm.
        guard withinMs > 0 else { return .decoded }
        let target = CMTime(value: withinMs, timescale: 1000)
        let landed = await awaitCompletion(within: Self.resumeSeekTimeout) { done in
            player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero, completionHandler: done)
        }
        guard landed != nil else {
            player.currentItem?.cancelPendingSeeks()
            Log.error("load: resume seek did not complete; aborting")
            return nil
        }
        player.pause()
        // The refusal can beat the verdict's arming: it was kept for this check.
        if let failure = takeStartFailure(of: itemId) { return .failed(failure) }
        let verdict: StartVerdict? = await awaitCompletion(within: Self.startRefusalWindow) { done in
            startVerdict = (itemId, done)
        }
        endStartVerdict()
        return verdict ?? .decoded
    }

    /// A failure of this item kept by `settleStartVerdict`, taken so it is answered once.
    private func takeStartFailure(of itemId: ObjectIdentifier) -> PlaybackItemFailure? {
        guard let early = pendingStartFailure, early.itemId == itemId else { return nil }
        pendingStartFailure = nil
        return early.failure
    }

    /// Drop the pending start verdict, if any. `abandon` answers a still-waiting `load` (on `unload`).
    func endStartVerdict(abandon: Bool = false) {
        if abandon { startVerdict?.done(.abandoned) }
        startVerdict = nil
        pendingStartFailure = nil
    }
}

// MARK: - A queue with nothing in it

extension AudioEngine {
    /// How long a queue may be empty before that is a fault: the end of the book, which empties it too, is known by then.
    private static let emptyQueueGrace: Duration = .seconds(1)

    /// Audio is asked for, the book isn't over, and the player holds nothing. It waits like that for ever, and Play alone
    /// doesn't help.
    private var hasLostItsQueue: Bool {
        isPlayRequested && !isLoading && !isPlayerDead && !queue.isEmpty && emptyQueue != .bookEnded
            && player.currentItem == nil
    }

    /// Look again in a moment, if the queue is empty now. Whatever changes what should play calls the look off.
    func watchEmptyQueue() {
        guard hasLostItsQueue else { return }
        emptyQueueWatch?.cancel()
        emptyQueueWatch = Task { [weak self] in
            try? await Task.sleep(for: Self.emptyQueueGrace)
            await self?.endEmptyQueueWatch()
        }
    }

    /// The last step of the watch's own task, which may have been called off while it slept or waited for its turn here.
    private func endEmptyQueueWatch() {
        guard !Task.isCancelled else { return }
        recoverEmptyQueue()
    }

    /// Start a book whose queue is empty again from its last known place, once. The next time, until the listener loads or
    /// moves, it is reported: the shared player then shows that the book couldn't be played, with a working Retry.
    func recoverEmptyQueue() {
        guard hasLostItsQueue else { return }
        let placeMs = decodeRecovery.placeMs
        guard emptyQueue == .fault else {
            Log.error("The player has nothing to play at \(placeMs) ms again; giving up")
            giveUp(.couldNotStart(detail: "empty queue at \(placeMs) ms"), atMs: placeMs)
            return
        }
        Log.error("The player has nothing to play at \(placeMs) ms, before the book's end; starting again there")
        emptyQueue = .faultAgain
        decodeRecovery.begin(atMs: placeMs)
        restart(atMs: placeMs, playing: true)
    }
}
