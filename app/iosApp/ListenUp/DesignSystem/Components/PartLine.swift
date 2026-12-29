import Foundation

/// The line under a part of a book, say one story of a collection.
enum PartLine {
    /// "from Low Water and Other Stories", which would say nothing under a part called the same as its book.
    static func from(part: String, book: String) -> String {
        part == book ? String(localized: "part.of_the_book") : String(localized: .partFrom(book))
    }
}
