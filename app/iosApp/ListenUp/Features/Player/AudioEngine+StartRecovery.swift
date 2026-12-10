import AVFoundation

/// Recovery from a start iOS itself refuses (#1839): the book is tried once without the volume-boost stage, and a
/// player or session a media-services reset has killed is rebuilt before the next start instead of after iOS's
/// notification. Split out of `AudioEngine.swift`; the stored state stays there because extensions cannot declare it.
extension AudioEngine {
    /// How long an expired audio session is left before the one retry: iOS is still restarting its media services.
    private static let sessionRestartDelay: Duration = .seconds(1)

    /// Drop the volume-boost stage if it may be why the book failed to start. `true` when the caller should rebuild
    /// the queue, whose items then carry no tap.
    func bypassGainStage(after failure: PlaybackItemFailure) -> Bool {
        guard sampleRing != nil else { return false }
        guard gainBypass.bypass(after: failure) else {
            if gainBypass.isBypassed {
                Log.error("Playback also failed without the volume stage: \(failure.logDescription)")
            }
            return false
        }
        Log.warning("The book did not start (\(failure.logDescription)); trying again without the volume stage")
        continuation.yield(.volumeBoostAvailable(false))
        return true
    }

    /// A book that failed as it began to play, after `load` returned. `true` when it is starting again without the
    /// volume-boost stage.
    func restartWithoutGainStage(after failure: PlaybackItemFailure) -> Bool {
        guard bypassGainStage(after: failure) else { return false }
        // A failed item can take the player's rate down with it, so what was asked for decides, not what is left.
        restart(atMs: decodeRecovery.intendedMs, playing: isPlayRequested)
        return true
    }

    /// The same during `load`, whose preroll is muted: rebuild at `positionMs` and let `startDecoding` try again.
    func prerollWithoutGainStage(after failure: PlaybackItemFailure?, at positionMs: Int64) -> Bool {
        guard let failure, !Task.isCancelled, !queue.isEmpty, bypassGainStage(after: failure),
              let index = SegmentMath.segmentIndex(forPositionMs: positionMs, in: segments),
              rebuildQueue(fromSegment: index) else { return false }
        pendingStartFailure = nil
        player.rate = rate
        return true
    }

    /// Why the item never became ready, or `nil` when it only timed out. It may not have reached the inbox yet, so
    /// the item itself is asked too; one AVFoundation has already dropped left no reason behind.
    func readinessFailure() -> PlaybackItemFailure? {
        if let pendingStartFailure { return pendingStartFailure.failure }
        guard let item = player.currentItem else { return PlaybackItemFailure(nil) }
        return item.status == .failed ? PlaybackItemFailure(item.error as NSError?) : nil
    }

    /// The first time the book is known to be playing, say whether it took dropping the volume-boost stage.
    func notePlaying() {
        guard decodeRecovery.isSettled, gainBypass.notePlayed() else { return }
        Log.warning("The book plays without the volume stage, output \(AudioOutput.current)")
    }

    /// Remember that a media-services reset killed the player, so the next `load` replaces it first.
    func noteMediaServicesReset(in failure: PlaybackItemFailure) {
        guard failure.isMediaServicesReset else { return }
        Log.warning("iOS reset its media services; the next start rebuilds the player")
        isPlayerDead = true
    }

    /// Configure the session for `load`, replacing a dead player first. An expired session is what a media-services
    /// reset leaves behind: the player is rebuilt and the session tried once more.
    func prepareSession() async -> Bool {
        if isPlayerDead { await rebuildAfterMediaServicesReset() }
        do {
            try activateForPlayback()
            return true
        } catch {
            guard Self.isExpiredSession(error) else { return failSession(error) }
        }
        Log.warning("The audio session has expired; rebuilding the player and trying again")
        await rebuildAfterMediaServicesReset()
        try? await Task.sleep(for: Self.sessionRestartDelay)
        guard !Task.isCancelled else { return false }
        do {
            try activateForPlayback()
            return true
        } catch {
            return failSession(error)
        }
    }

    /// iOS's `'!ses'`: the app's session died with the media services.
    nonisolated static func isExpiredSession(_ error: Error) -> Bool {
        (error as NSError).code == AVAudioSession.ErrorCode.expiredSession.rawValue
    }

    /// Configure the shared session for spoken-audio playback.
    private func activateForPlayback() throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .spokenAudio)
        try session.setActive(true)
    }

    /// Playback would otherwise start into dead silence.
    private func failSession(_ error: Error) -> Bool {
        Log.error("Failed to configure audio session", error: error)
        continuation.yield(.failed(.couldNotStart(detail: "audio session / queue")))
        return false
    }
}
