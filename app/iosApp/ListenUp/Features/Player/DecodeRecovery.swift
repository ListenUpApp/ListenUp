import AVFoundation

/// An item's playback failure reduced to the `Sendable` facts the engine acts on: the error's domain and code,
/// plus its underlying causes for the log.
nonisolated struct PlaybackItemFailure: Sendable, Equatable {
    let domain: String
    let code: Int
    /// The error's chain of causes ([ErrorCauses.detail]), or nil when it has none to add. Only the log reads it.
    let causes: String?

    init(domain: String, code: Int, causes: String? = nil) {
        self.domain = domain
        self.code = code
        self.causes = causes
    }

    /// The failure an `AVPlayerItem` posted with `failedToPlayToEndTimeNotification`; `nil` when it carried no error.
    init(_ error: NSError?) {
        self.init(
            domain: error?.domain ?? "unknown",
            code: error?.code ?? 0,
            causes: error.flatMap(ErrorCauses.detail(of:))
        )
    }

    /// AVFoundation's "Cannot Decode" (-11821). On iOS 27 the xHE-AAC decoder refuses to begin at certain exact
    /// positions in a file it plays straight through, so starting a second or two earlier gets past it.
    var isDecodeFailure: Bool {
        domain == AVFoundationErrorDomain && code == AVError.Code.decodeFailed.rawValue
    }

    /// iOS restarted its media services under the app: every audio object it held is dead.
    var isMediaServicesReset: Bool {
        domain == AVFoundationErrorDomain && code == AVError.Code.mediaServicesWereReset.rawValue
    }

    /// The failure typed for the shared player, exactly as the item's `.failed` status would be.
    var engineFailure: EngineFailure {
        AudioEngine.failure(for: NSError(domain: domain, code: code))
    }

    /// `"<domain> <code>"`, the form every engine failure detail carries into the log.
    var detail: String { "\(domain) \(code)" }

    /// [detail], followed by the causes beneath it when there are any.
    var logDescription: String { causes.map { "\(detail) [\($0)]" } ?? detail }
}

/// What the engine does about an item that failed to play.
nonisolated enum DecodeRecoveryDecision: Sendable, Equatable {
    /// Rebuild the item and start it at this whole-book position.
    case restart(atMs: Int64)
    /// Report the failure: the shared player shows that the book couldn't be started, with a working Retry.
    case giveUp(EngineFailure)
}

/// What the engine does with a position sample.
nonisolated enum PositionSampleVerdict: Sendable, Equatable {
    /// The listener's place: report it.
    case report
    /// From before a start the engine began on its own: neither the listener's place nor news to anyone.
    case hold
    /// The start skipped ahead instead of playing on: start again at this whole-book position.
    case restart(atMs: Int64)
}

/// Where to start again when the decoder cannot begin at a position: a little earlier each time, never later.
///
/// The xHE-AAC decoder cannot begin at certain exact positions in a file it plays straight through. iOS 27 refuses
/// such a start (`decide`); iOS 26 silently begins 2.5 to 5 s later instead (`observe`). Either way, starting a
/// second or two earlier gets past it, and both draw on the same bounded nudges.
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
    /// A landed start whose next sample is this far past it skipped ahead rather than playing on. Samples arrive
    /// every 250 ms, so playback at 3x moves at most 750 ms between them; iOS 26's skips measure 2.5 to 5 s.
    static let skippedAheadMs: Int64 = 1_500
    /// The most samples held while waiting for the engine's own restart to land: one second of ticks. A skip leaves
    /// a stray sample or two in flight; a restart that never shows its landing must not freeze the reported place.
    static let maxHeldSamples = 4

    /// The position the engine is trying to start at.
    private(set) var intendedMs: Int64 = 0
    /// The most recent position the engine asked AVFoundation to start at: the intended one or a nudge.
    private var startMs: Int64 = 0
    private var nudgesUsed = 0
    /// A position sample has shown the player at the start, so the move there is no longer under way.
    private(set) var hasLanded = false
    /// Playback has run on past the start, so a later failure is not a refused start.
    private(set) var isSettled = false
    private var lastGoodMs: Int64 = 0
    /// The engine started again on its own after a skip, and that start has not landed yet.
    private var awaitingOwnRestart = false
    private var heldSamples = 0

    /// Where the book is, as far as is known: the last place it played through, or the start it has yet to run on from.
    var placeMs: Int64 { isSettled ? lastGoodMs : intendedMs }

    /// A load or seek is starting playback at `positionMs`: the nudge budget starts afresh from there.
    mutating func begin(atMs positionMs: Int64) {
        intendedMs = positionMs
        startMs = positionMs
        nudgesUsed = 0
        hasLanded = false
        isSettled = false
        awaitingOwnRestart = false
    }

    /// A position sample from the player, for a start in a file whose first sample is whole-book `floorMs`. Ignored
    /// until one shows the start has landed, so a tick from before a seek cannot pass for the new start having
    /// played on. A start that skipped ahead instead of playing on gets a nudge earlier; once the nudges are spent it
    /// plays on from where it landed, since the book does play from there, only later than asked. Until a start the
    /// engine began on its own lands, the samples still arriving are from the skip it is undoing, so they are held.
    @discardableResult
    mutating func observe(positionMs: Int64, floorMs: Int64) -> PositionSampleVerdict {
        if !hasLanded, (startMs - Self.landedWithinMs)..<(startMs + Self.settledAfterMs) ~= positionMs {
            hasLanded = true
            awaitingOwnRestart = false
        }
        if awaitingOwnRestart {
            heldSamples += 1
            if heldSamples <= Self.maxHeldSamples { return .hold }
            awaitingOwnRestart = false
        }
        if hasLanded, !isSettled, positionMs >= startMs + Self.skippedAheadMs {
            if let nudgedMs = nextNudge(floorMs: floorMs) {
                awaitingOwnRestart = true
                heldSamples = 0
                return .restart(atMs: nudgedMs)
            }
            isSettled = true
        }
        if hasLanded, positionMs >= startMs + Self.settledAfterMs { isSettled = true }
        if isSettled { lastGoodMs = positionMs }
        return .report
    }

    /// Decide what to do about `failure`, for an item whose file starts at whole-book `floorMs`.
    mutating func decide(_ failure: PlaybackItemFailure, floorMs: Int64) -> DecodeRecoveryDecision {
        guard failure.isDecodeFailure else { return .giveUp(failure.engineFailure) }
        if isSettled { begin(atMs: placeMs) }
        if let nudgedMs = nextNudge(floorMs: floorMs) { return .restart(atMs: nudgedMs) }
        let intended = max(intendedMs, floorMs)
        let tried = Set(Self.nudgesMs.map { max(floorMs, intended - $0) }.filter { $0 < intended }).count
        let starts = tried == 1 ? "start" : "starts"
        return .giveUp(.couldNotStart(
            detail: "\(failure.detail) starting at \(intendedMs) ms; \(tried) earlier \(starts) also refused"))
    }

    /// The next position to start at, earlier than every one tried so far and no earlier than `floorMs`; `nil` once
    /// the nudges are spent. Taking one makes it the start to watch land.
    private mutating func nextNudge(floorMs: Int64) -> Int64? {
        let triedMs = startMs
        let intended = max(intendedMs, floorMs)
        while nudgesUsed < Self.nudgesMs.count {
            let candidate = max(floorMs, intended - Self.nudgesMs[nudgesUsed])
            nudgesUsed += 1
            guard candidate < triedMs else { continue }
            startMs = candidate
            hasLanded = false
            return candidate
        }
        return nil
    }
}
