import Foundation
import Shared

/// Every sentence of the reading-order editor, its list of books to add, and the note about new books. Pure, so each is
/// unit-tested.
enum ReadingOrderEditorText {
    // MARK: - The editor

    /// "In This Order · 12"
    static func booksHeading(_ count: Int) -> String {
        String(format: String(localized: "series.order_books_heading_ios"), Int32(count))
    }

    /// Under an order's series, new or made: "Books can come from Cosmere and its sub-series. Everyone who can see
    /// Cosmere can choose this order.", the first part only where there are sub-series.
    static func seriesNote(seriesName: String, hasSubSeries: Bool) -> String {
        hasSubSeries
            ? String(localized: .seriesOrderNewNote(seriesName))
            : String(localized: .seriesOrderNewNoteFlat(seriesName))
    }

    /// The question's title, for VoiceOver and for where the system shows one: "Delete Ultimate Read Order?"
    static func deleteTitle(_ orderName: String) -> String { String(localized: .seriesOrderDeleteTitle(orderName)) }

    /// Who the delete reaches: "3 people follow “Ultimate Read Order”, you included. You'll all stop…"
    static func deleteMessage(_ followers: any OrderFollowersUi, orderName: String) -> String {
        switch followers.sealedType() {
        case .counting, .unknown: String(localized: .seriesOrderDeleteBodyUnknownIos(orderName))
        case .nobody: String(localized: .seriesOrderDeleteBodyNobodyIos(orderName))
        case .onlyYou: String(localized: .seriesOrderDeleteBodyOnlyYouIos(orderName))
        case .onePerson: String(localized: .seriesOrderDeleteBodyOnePersonIos(orderName))
        case .people(let peopleType): people(peopleType.value, orderName: orderName)
        }
    }

    private static func people(_ people: OrderFollowersUiPeople, orderName: String) -> String {
        let format = people.includesYou
            ? String(localized: "series.order_delete_body_people_with_you_ios")
            : String(localized: "series.order_delete_body_people_ios")
        return String(format: format, people.count, orderName)
    }

    // MARK: - Books to add

    /// "Add (2)", or "Add" while nothing is chosen.
    static func addButton(_ count: Int) -> String {
        count == 0
            ? String(localized: "common.add")
            : String(format: String(localized: "series.order_add_count_ios"), Int32(count))
    }

    /// The line under a book's title: "In the order · 2", "Book 3.5 · added at the end", "Added at the end", "Book 4".
    static func bookToAdd(sequence: String?, numberInOrder: Int?, isSelected: Bool) -> String? {
        if let numberInOrder {
            return String(format: String(localized: "series.order_already_in_short"), Int32(numberInOrder))
        }
        let parts = [
            sequence.map { String(localized: .seriesBookSequence($0)) },
            isSelected ? String(localized: "series.order_will_be_added_ios") : nil
        ].compactMap(\.self)
        guard !parts.isEmpty else { return nil }
        let line = parts.joined(separator: " · ")
        return line.prefix(1).localizedUppercase + line.dropFirst()
    }

    /// "Mara Voss · 9 hr, 12 min", for a book from outside the series.
    static func origin(of book: BookRow) -> String? {
        let facts = [
            book.authorNames.isEmpty ? nil : book.authorNames,
            book.duration > 0 ? DurationFormatting.abbreviated(ms: book.duration) : nil
        ].compactMap(\.self)
        return facts.isEmpty ? nil : facts.joined(separator: " · ")
    }

    /// "2 Parts", for a book of which parts are chosen.
    static func parts(_ count: Int) -> String {
        count == 1
            ? String(localized: "series.order_part_count_one_ios")
            : String(format: String(localized: "series.order_part_count_ios"), Int32(count))
    }

    /// "Chapters changed. Choose Again"
    static var chaptersChanged: String {
        "\(String(localized: "series.order_chapters_changed")) \(String(localized: "series.order_choose_again_ios"))"
    }

    // MARK: - What VoiceOver hears

    /// "The Final Empire, position 2 of 12"
    static func moved(title: String, position: Int32, total: Int32) -> String {
        String(format: String(localized: "series.order_moved_a11y"), title, position, total)
    }

    /// "Removed Elantris"
    static func removed(_ title: String) -> String { String(localized: .seriesOrderBookRemoved(title)) }

    /// "Undo: added Edgedancer", "Undo: added 2 parts", or "Undo: added 3 to the order" with whole books among them.
    static func undoAdding(partNames: [String], bookCount: Int) -> String {
        if bookCount > 0 {
            return String(
                format: String(localized: "series.order_added_mixed_undo_a11y"), Int32(partNames.count + bookCount)
            )
        }
        if partNames.count == 1, let name = partNames.first {
            return String(localized: .seriesOrderAddedUndoA11Y(name))
        }
        return String(format: String(localized: "series.order_added_parts_undo_a11y"), Int32(partNames.count))
    }

    /// "Undo removing Elantris"
    static func undoRemoving(_ title: String) -> String { String(localized: .seriesOrderUndoRemoveA11YIos(title)) }

    /// "Added 2 books"
    static func added(_ count: Int) -> String {
        count == 1
            ? String(localized: "series.order_added_one")
            : String(format: String(localized: "series.order_added"), Int32(count))
    }

    /// "Deleted Ultimate Read Order"
    static func deleted(_ orderName: String) -> String { String(localized: .seriesOrderDeleted(orderName)) }

    // MARK: - New books

    /// "2 new books in Cosmere aren't in this order"
    static func newBooks(_ count: Int, in seriesName: String) -> String {
        count == 1
            ? String(localized: .seriesOrderNewBooksOne(seriesName))
            : String(format: String(localized: "series.order_new_books"), Int32(count), seriesName)
    }

    /// "Add Them"
    static func addNewBooks(_ count: Int) -> String {
        String(localized: count == 1 ? "series.order_new_books_add_one_ios" : "series.order_new_books_add_ios")
    }
}
