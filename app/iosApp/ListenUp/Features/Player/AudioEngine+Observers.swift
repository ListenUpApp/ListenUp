import AVFoundation

/// A raw framework callback (KVO / periodic time observer / `NotificationCenter`), funneled
/// through the engine's single ordered inbox so they are drained in FIFO order on the actor.
/// Carries only `Sendable` values so it can cross from the callback thread to the actor safely.
nonisolated enum EngineSignal: Sendable {
    case timeControl(AVPlayer.TimeControlStatus)
    case periodicTick
    /// `atStop` when the item had an end of its own: see `AudioEngine+Stop.swift`.
    case itemEnded(ObjectIdentifier, atStop: Bool)
    case itemFailedToPlay(ObjectIdentifier, PlaybackItemFailure)
    case currentItemChanged
    case itemStatus(ObjectIdentifier, AVPlayerItem.Status, errorMessage: String?, failure: PlaybackItemFailure)
}

/// AVFoundation KVO, periodic time observer, and notification observers plus the FIFO signal handlers.
///
/// Split out of `AudioEngine.swift` so the actor core stays compact; stored observer tokens live on
/// `AudioEngine` because Swift extensions cannot declare stored properties.
extension AudioEngine {
    /// Drain one funneled signal on the actor. Called only by the ordered drain loop, so all these
    /// handlers run serially in the order the callbacks fired.
    func handle(_ signal: EngineSignal) {
        switch signal {
        case .timeControl(let status): handleTimeControlStatus(status)
        case .periodicTick: emitPosition()
        case .itemEnded(let itemId, let atStop): handleItemEnded(itemId, atStop: atStop)
        case .itemFailedToPlay(let itemId, let failure): handleItemFailedToPlay(itemId, failure)
        case .currentItemChanged: handleCurrentItemChanged()
        case .itemStatus(let itemId, let status, let msg, let failure):
            handleItemStatus(itemId, status, errorMessage: msg, failure: failure)
        }
    }

    /// Observe the player-level `timeControlStatus` — the authoritative "is audio advancing?"
    /// signal. Registered per `load` (like the other observers); `timeControlStatus` is a
    /// property of the player, not the item, so it survives queue rebuilds within a load.
    func observeTimeControlStatus() {
        timeControlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            guard let self else { return }
            let status = player.timeControlStatus
            self.signalContinuation.yield(.timeControl(status))
        }
    }

    /// Map `timeControlStatus` onto the engine's `buffering`/`ready` status.
    /// `.waitingToPlayAtSpecifiedRate` means the player wants to play but is stalled buffering;
    /// `.playing` means samples are actually flowing. `.paused` emits nothing — a paused
    /// player's status is owned by the coordinator's phase, not the engine.
    private func handleTimeControlStatus(_ status: AVPlayer.TimeControlStatus) {
        switch status {
        case .waitingToPlayAtSpecifiedRate:
            continuation.yield(.statusChanged(.buffering))
        case .playing:
            continuation.yield(.statusChanged(.ready))
        case .paused:
            break
        @unknown default:
            break
        }
    }

    func installTimeObserver() {
        if let timeObserver {
            player.removeTimeObserver(timeObserver)
        }
        // Sample ~every 250 ms. The callback captures only the `actor` (which is
        // `Sendable`) and hops back onto it before touching the `AVQueuePlayer`.
        let interval = CMTime(value: 250, timescale: 1000)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] _ in
            guard let self else { return }
            self.signalContinuation.yield(.periodicTick)
        }
    }

    private func emitPosition() {
        // A dropped item leaves the player's time NaN, and `Int64(_:)` traps on it. No item, no position.
        let elapsed = player.currentTime()
        guard elapsed.isNumeric, let currentSegmentIndex else { return }
        // A fresh item waiting on its deferred seek (a cross-segment seek, a decode restart) plays from its
        // start until it is ready: that time is not the listener's place, and saving it would lose the book.
        guard pendingSeekWithinSegmentMs == nil else { return }
        let elapsedMs = Int64(CMTimeGetSeconds(elapsed) * 1000)
        let positionMs = EngineClock.wholeBookPositionMs(
            currentSegmentIndex: currentSegmentIndex,
            segments: segments,
            segmentElapsedMs: elapsedMs
        )
        // A start iOS 26's decoder skipped past is not the listener's place either: start again earlier instead.
        guard isListenerPosition(positionMs) else { return }
        forgetLiftedStop(playedTo: positionMs)
        notePlaying()
        lastPlacesMs[currentSegmentIndex] = positionMs
        continuation.yield(.position(ms: positionMs, rate: Double(player.rate)))
    }

    func observeEnd() {
        if let endObserver {
            NotificationCenter.default.removeObserver(endObserver)
        }
        endObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification,
            object: nil,
            queue: .main
        ) { [weak self] notification in
            guard let self else { return }
            guard let endedItem = notification.object as? AVPlayerItem else { return }
            // Pass the identity, not the non-`Sendable` `AVPlayerItem`, across the hop.
            let endedItemId = ObjectIdentifier(endedItem)
            // Read here, as close to the end as can be: an end at the stop must not pass for the end of the file. A stop
            // that went even before this is what `settleLiftedStop` is for.
            let atStop = endedItem.forwardPlaybackEndTime.isNumeric
            self.signalContinuation.yield(.itemEnded(endedItemId, atStop: atStop))
        }
    }

    /// Log AVFoundation error-log entries. These surface transient HTTP/streaming
    /// failures (e.g. ATS blocking a cleartext URL, a 403/500 on a range request, a
    /// TLS-trust failure) that often *don't* flip the item to `.failed` — the player
    /// just never starts. The single most useful signal for diagnosing why a stream
    /// won't play when the downloaded file plays fine.
    func observeErrorLog() {
        if let errorLogObserver {
            NotificationCenter.default.removeObserver(errorLogObserver)
        }
        errorLogObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.newErrorLogEntryNotification,
            object: nil,
            queue: .main
        ) { notification in
            guard let item = notification.object as? AVPlayerItem,
                  let event = item.errorLog()?.events.last else { return }
            Log.error(
                "AVPlayer streaming error: status=\(event.errorStatusCode) " +
                    "domain=\(event.errorDomain) comment=\(event.errorComment ?? "—") " +
                    "uri=\(UrlRedaction.withoutQuery(event.uri))"
            )
        }
    }

    private func handleItemEnded(_ itemId: ObjectIdentifier, atStop: Bool) {
        if settleLiftedStop(endedItem: itemId) { return }
        if atStop { return handleEndedAtStop() }
        guard let last = queue.last else { return }
        // The whole book has ended only when the *final* segment's item finishes.
        if ObjectIdentifier(last.item) == itemId, last.segmentIndex == segments.count - 1 {
            emptyQueue = .bookEnded
            continuation.yield(.ended)
        }
    }

    /// Re-attach per-item observers whenever the current item changes — start of
    /// playback, a natural segment advance, or a queue rebuild from a seek.
    func observeCurrentItemTransitions() {
        currentItemObservation = player.observe(\.currentItem, options: [.initial, .new]) { [weak self] _, _ in
            guard let self else { return }
            self.signalContinuation.yield(.currentItemChanged)
        }
    }

    private func handleCurrentItemChanged() {
        noteSkippedFile()
        attachItemObservers(to: player.currentItem)
        holdQueueAtEnd()
        watchEmptyQueue()
    }

    /// The player leaves a file it can't play by itself, sometimes before that file's status was ever observed, and nothing
    /// else says that it failed. Unnoticed, the book would play on without it.
    private func noteSkippedFile() {
        guard isPlayRequested || isLoading else { return }
        let passed = queue.prefix { $0.item !== player.currentItem }
        guard let item = passed.first(where: { $0.item.status == .failed })?.item else { return }
        handleItemStatusFailed(
            ObjectIdentifier(item), errorMessage: item.error?.localizedDescription,
            failure: PlaybackItemFailure(item.error as NSError?))
    }

    private func attachItemObservers(to item: AVPlayerItem?) {
        statusObservation = nil
        guard let item else { return }
        statusObservation = item.observe(\.status, options: [.initial, .new]) { [weak self] item, _ in
            guard let self else { return }
            let status = item.status
            // The causes beneath AVFoundation's error, for the log: the top error is often a generic one.
            let errorMessage = item.error.map { error in
                let description = error.localizedDescription
                return ErrorCauses.detail(of: error).map { "\(description) [\($0)]" } ?? description
            }
            // Typed from the NSError domain/code — the localized text alone rarely names the cause
            // (ATS, TLS trust, HTTP status); the failure's detail carries both for the log.
            let failure = PlaybackItemFailure(item.error as NSError?)
            self.signalContinuation.yield(
                .itemStatus(ObjectIdentifier(item), status, errorMessage: errorMessage, failure: failure))
        }
    }

    private func handleItemStatus(
        _ itemId: ObjectIdentifier, _ status: AVPlayerItem.Status, errorMessage: String?, failure: PlaybackItemFailure
    ) {
        switch status {
        case .readyToPlay:
            // An item of a queue that is gone can still report. It neither takes the new one's seek nor starts it.
            guard player.currentItem.map(ObjectIdentifier.init) == itemId else { return }
            // A deferred cross-segment seek (set by `seek(toMs:)`, which rebuilds the queue and
            // can't seek an unprepared item). The initial resume seek is done inline in `load`,
            // which clears `pendingSeekWithinSegmentMs`, so this only fires for later seeks.
            if let pending = pendingSeekWithinSegmentMs {
                pendingSeekWithinSegmentMs = nil
                player.seek(
                    to: CMTime(value: pending, timescale: 1000),
                    toleranceBefore: .zero, toleranceAfter: .zero
                )
            }
            // Readiness unblocks `load`'s seek-before-play. The buffering↔playing signal is NOT
            // emitted here — `isReadyToPlay` means "playable", not "playing"; `timeControlStatus`
            // owns that distinction so the UI can't claim "playing" during the startup buffer.
            resumeReadyIfWaiting(true)
        case .failed:
            handleItemStatusFailed(itemId, errorMessage: errorMessage, failure: failure)
        case .unknown:
            break
        @unknown default:
            break
        }
    }

    /// The item's status failed. Only an item in the live queue counts: a recovery rebuilds the queue, and a late
    /// callback about the item it replaced must not fail the new start.
    private func handleItemStatusFailed(
        _ itemId: ObjectIdentifier, errorMessage: String?, failure: PlaybackItemFailure
    ) {
        guard let entry = queue.first(where: { ObjectIdentifier($0.item) == itemId }) else { return }
        Log.error(
            "AVPlayerItem failed: \(errorMessage ?? "unknown error") [\(failure.engineFailure)], "
                + "output \(AudioOutput.current)")
        noteMediaServicesReset(in: failure)
        if isLoading {
            settleStartVerdict(for: itemId, with: failure)
        } else if !restartWithoutGainStage(after: failure) {
            giveUp(failure.engineFailure, atMs: placeWhereItFailed(segment: entry.segmentIndex))
        }
    }
}
