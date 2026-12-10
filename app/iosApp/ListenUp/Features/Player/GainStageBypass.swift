import Foundation

/// Whether the loaded book plays without the volume-boost stage. Every item carries an audio tap for the boost; when a
/// book will not start, the tap is the one thing in the way that the book can do without (#1839), so a failed start is
/// tried once more without it. Afresh for every load, so one bad start costs no later book its boost.
nonisolated struct GainStageBypass: Equatable {
    private(set) var isBypassed = false
    private var hasPlayed = false

    /// Whether `failure` should be answered by starting again without the stage. At most once a load, and only before
    /// the book has played: the stage is not why a book that was playing stopped. Failures with a known cause (the
    /// network, the format, a refused position, a media-services reset) have their own answers.
    mutating func bypass(after failure: PlaybackItemFailure) -> Bool {
        guard !isBypassed, !hasPlayed, !failure.isDecodeFailure, !failure.isMediaServicesReset,
              case .couldNotStart = failure.engineFailure else { return false }
        isBypassed = true
        return true
    }

    /// The book has played. `true` the first time, when it took bypassing the stage to get there.
    mutating func notePlayed() -> Bool {
        guard !hasPlayed else { return false }
        hasPlayed = true
        return isBypassed
    }
}
