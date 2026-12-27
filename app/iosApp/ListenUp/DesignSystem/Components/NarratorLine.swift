import Foundation

/// Who reads a book, in a card's one line: "Read by Kate Reading, Michael Kramer" or "Narrated by AI".
enum NarratorLine {
    /// Nil when nobody is known to read it.
    static func text(names: String?, narratedByAi: Bool) -> String? {
        if narratedByAi { return String(localized: "book.narrated_by_ai") }
        guard let names, !names.isEmpty else { return nil }
        return String(localized: .libraryCardReadBy(names))
    }
}
