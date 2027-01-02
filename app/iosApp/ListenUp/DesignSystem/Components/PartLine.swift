import Foundation
@preconcurrency import Shared

/// The line under a part of a book, say one story of a collection.
enum PartLine {
    /// "from Low Water and Other Stories", which would say nothing under a part called the same as its book.
    static func from(part: String, book: String) -> String {
        part == book ? String(localized: "part.of_the_book") : String(localized: .partFrom(book))
    }

    /// What VoiceOver says of a chapter: `plays`, and that it leaves the part where there is one to leave.
    static func leaving(_ part: String?, plays: String) -> String {
        part.map { String(format: String(localized: "part.leaves_a11y"), plays, $0) } ?? plays
    }

    /// The same line from the shared note of a part, or nil for a note of a whole book.
    static func from(_ note: any EntryNote) -> String? {
        switch note.sealedType() {
        case .fromBook(let from): String(localized: .partFrom(from.value.bookTitle))
        case .partOfTheBook: String(localized: "part.of_the_book")
        case .otherSeries, .outsideThisSeries: nil
        }
    }
}
