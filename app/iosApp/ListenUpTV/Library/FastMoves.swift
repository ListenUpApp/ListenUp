import Foundation

/// Tells whether the focus is running along a long list, when the letter it is at helps more than the covers do.
struct FastMoves {
    /// Steps closer together than this are a held button or a hard swipe.
    static let gap: TimeInterval = 0.3
    /// A few quick presses are still somebody looking at each book.
    static let steps = 4

    private var last: Date?
    private var count = 0

    mutating func move(at time: Date) -> Bool {
        count = last.map { time.timeIntervalSince($0) < Self.gap } == true ? count + 1 : 0
        last = time
        return count >= Self.steps
    }
}

extension LetterRun {
    /// The letter that a place in the list files under.
    static func letter(at index: Int, in runs: [LetterRun]) -> String? {
        runs.last { $0.firstIndex <= index }?.letter
    }
}
