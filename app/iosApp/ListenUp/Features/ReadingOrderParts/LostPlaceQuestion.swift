import Foundation

/// "Play Low Water?" / "You're at Ch 31 · 12:40 in Winter Tales now."
struct LostPlaceQuestion: Equatable {
    let entryId: String
    let name: String
    let bookTitle: String?
    /// The listener's place in the book, which playing the part overwrites.
    let lost: HistorySpot
}

/// The sentences about one part of a book. Pure over native values, so each is unit-tested.
enum PartText {
    /// "Play Low Water?"
    static func title(_ question: LostPlaceQuestion) -> String {
        String(localized: .partPlayTitleIos(question.name))
    }

    /// "You’re at Ch 31 · 12:40 in Winter Tales now."
    static func message(_ question: LostPlaceQuestion) -> String {
        let place = HistoryText.place(question.lost)
        guard let book = question.bookTitle else { return String(localized: .historyGoBackMessageIos(place)) }
        return String(localized: .partPlayMessageIos(place, book))
    }

    /// "Playing Low Water. You were at Ch 31 · 12:40"
    static func playing(_ name: String, left: HistorySpot) -> String {
        String(localized: .partPlaying(name, HistoryText.place(left)))
    }
}
