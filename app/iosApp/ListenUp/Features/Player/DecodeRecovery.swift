import AVFoundation

/// An item's playback failure reduced to the `Sendable` facts the engine acts on: the error's domain and code.
nonisolated struct PlaybackItemFailure: Sendable, Equatable {
    let domain: String
    let code: Int

    init(domain: String, code: Int) {
        self.domain = domain
        self.code = code
    }

    /// The failure an `AVPlayerItem` posted with `failedToPlayToEndTimeNotification`; `nil` when it carried no error.
    init(_ error: NSError?) {
        self.init(domain: error?.domain ?? "unknown", code: error?.code ?? 0)
    }

    /// AVFoundation's "Cannot Decode" (-11821). On iOS 27 the xHE-AAC decoder refuses to begin at certain exact
    /// positions in a file it plays straight through, so starting a second or two earlier gets past it.
    var isDecodeFailure: Bool {
        domain == AVFoundationErrorDomain && code == AVError.Code.decodeFailed.rawValue
    }

    /// The failure typed for the shared player, exactly as the item's `.failed` status would be.
    var engineFailure: EngineFailure {
        AudioEngine.failure(for: NSError(domain: domain, code: code))
    }

    /// `"<domain> <code>"`, the form every engine failure detail carries into the log.
    var detail: String { "\(domain) \(code)" }
}

/// What the engine does about an item that failed to play.
nonisolated enum DecodeRecoveryDecision: Sendable, Equatable {
    /// Rebuild the item and start it at this whole-book position.
    case restart(atMs: Int64)
    /// Report the failure: the shared player shows that the book couldn't be started, with a working Retry.
    case giveUp(EngineFailure)
}

/// Where to start again when the decoder refuses to begin at a position: a little earlier each time, never later.
///
/// The position the engine is trying to reach is the last seek or load target while playback has not yet run on
/// from it, and the last position it played through once it has (a failure there is mid-play, not a refused start).
/// Nudges are bounded and clamp at the start of the file being played, so recovery never crosses into another file
/// and never retries a position that was already refused.
nonisolated struct DecodeRecovery: Equatable {
    /// How far before the intended position each successive retry starts.
    static let nudgesMs: [Int64] = [1_000, 2_000, 3_000]
    /// Playback this far past its start has decoded it.
    static let settledAfterMs: Int64 = 500
    /// A position sample this close to the start shows the start has landed; one further away is from before it.
    static let landedWithinMs: Int64 = 1_000

    /// The position the engine is trying to start at.
    private(set) var intendedMs: Int64 = 0
    /// The most recent position the engine asked AVFoundation to start at: the intended one or a nudge.
    private var startMs: Int64 = 0
    private var nudgesUsed = 0
    private var hasLanded = false
    private var isSettled = false
    private var lastGoodMs: Int64 = 0

    /// A load or seek is starting playback at `positionMs`: the nudge budget starts afresh from there.
    mutating func begin(atMs positionMs: Int64) {
        intendedMs = positionMs
        startMs = positionMs
        nudgesUsed = 0
        hasLanded = false
        isSettled = false
    }

    /// A position sample from the player. Ignored until one shows the start has landed, so a tick from before a
    /// seek cannot pass for the new start having played on.
    mutating func observe(positionMs: Int64) {
        if !hasLanded, (startMs - Self.landedWithinMs)..<(startMs + Self.settledAfterMs) ~= positionMs {
            hasLanded = true
        }
        if hasLanded, positionMs >= startMs + Self.settledAfterMs { isSettled = true }
        if isSettled { lastGoodMs = positionMs }
    }

    /// Decide what to do about `failure`, for an item whose file starts at whole-book `floorMs`.
    mutating func decide(_ failure: PlaybackItemFailure, floorMs: Int64) -> DecodeRecoveryDecision {
        guard failure.isDecodeFailure else { return .giveUp(failure.engineFailure) }
        if isSettled { begin(atMs: lastGoodMs) }
        let refusedMs = startMs
        let intended = max(intendedMs, floorMs)
        while nudgesUsed < Self.nudgesMs.count {
            let candidate = max(floorMs, intended - Self.nudgesMs[nudgesUsed])
            nudgesUsed += 1
            guard candidate < refusedMs else { continue }
            startMs = candidate
            hasLanded = false
            return .restart(atMs: candidate)
        }
        let tried = Set(Self.nudgesMs.map { max(floorMs, intended - $0) }.filter { $0 < intended }).count
        let starts = tried == 1 ? "start" : "starts"
        return .giveUp(.couldNotStart(
            detail: "\(failure.detail) starting at \(intendedMs) ms; \(tried) earlier \(starts) also refused"))
    }
}
