import Foundation

/// Where one chapter begins and ends in the book.
struct ChapterSpan: Equatable {
    let startMs: Int64
    let endMs: Int64

    /// Short of the chapter's end, where the next one would begin by itself.
    var lastMs: Int64 { max(startMs, endMs - 1_000) }

    func clamp(_ positionMs: Int64) -> Int64 { min(max(positionMs, startMs), lastMs) }
}

/// Left or Right held down in the player. The line on the screen runs ahead, and the book goes there once the button is
/// let go: one jump, rather than snatches of sound all the way.
@Observable
final class HeldSkip {
    /// Where the book will go when the button is let go, or nil while none is held.
    private(set) var targetMs: Int64?

    @ObservationIgnored private var holding: Task<Void, any Error>?

    /// Longer than a press, so that one press never counts as holding.
    private static let heldAfter: Duration = .milliseconds(500)
    private static let stepEvery: Duration = .milliseconds(250)
    /// From here on it goes twice as fast.
    private static let fasterAfter: Duration = .seconds(2)

    /// A button went down. The press itself skips as usual, before this.
    func pressed(stepMs: Int64, in chapter: ChapterSpan, from positionMs: @escaping () -> Int64) {
        holding?.cancel()
        holding = Task { [weak self] in
            // Letting go cancels the wait, which throws and ends this.
            try await Task.sleep(for: Self.heldAfter)
            let from = positionMs()
            var heldFor = Self.stepEvery
            while !Task.isCancelled {
                self?.targetMs = Self.target(fromMs: from, stepMs: stepMs, heldFor: heldFor, in: chapter)
                try await Task.sleep(for: Self.stepEvery)
                heldFor += Self.stepEvery
            }
        }
    }

    /// Where to go now that the button is up, or nil when it was only pressed.
    func released() -> Int64? {
        holding?.cancel()
        holding = nil
        defer { targetMs = nil }
        return targetMs
    }

    /// Where a skip that is held has got to after this long. It never leaves the chapter: the worst that leaning on the
    /// remote can do is reach the end of it.
    static func target(fromMs: Int64, stepMs: Int64, heldFor: Duration, in chapter: ChapterSpan) -> Int64 {
        let steps = Int64(heldFor / stepEvery)
        let counted = steps + max(0, steps - Int64(fasterAfter / stepEvery))
        return chapter.clamp(fromMs + stepMs * counted)
    }

    /// Where a finger that moved by `share` of the touch surface takes the place: half the chapter from edge to edge.
    static func scrubbed(fromMs: Int64, by share: Double, in chapter: ChapterSpan) -> Int64 {
        chapter.clamp(fromMs + Int64(share * Double(chapter.endMs - chapter.startMs) / 2))
    }
}
