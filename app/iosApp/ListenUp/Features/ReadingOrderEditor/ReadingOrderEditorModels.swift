import Foundation
import ListenupContract
import Shared
import SwiftUI

// Native, value-typed projections of the reading-order editor, snapshotted once in the observer's `apply` (iosApp
// rule 8): a Swift Export-bridged object never reaches a `ForEach`.

/// One place of the order being edited. Identified by its entry, not its book: an order may hold a book twice.
struct ReadingOrderRow: Identifiable, Hashable {
    let id: String
    var number: Int
    /// The book's title, or the name of a part of one.
    let title: String
    /// "Mistborn Era 1 · Book 2", "Also in Cosmere", the series' name, or "from Winter Tales · Ch 73–89" for a part.
    let place: String
    /// `place` in words, where it has a run of chapters in it.
    var spokenPlace: String?
    /// A part of a book, whose name and chapters can be changed.
    var isPart = false
    /// A whole book with chapters to choose a part of.
    var offersPart = false
    /// A rescan changed the chapters the part was made from.
    var hasLostChapters = false
}

extension ReadingOrderRow {
    init(_ row: OrderedBookRow, offersPart: Bool) {
        self.init(
            id: row.entryId,
            number: Int(row.number),
            title: row.title,
            place: SeriesOrderText.place(of: row),
            spokenPlace: SeriesOrderText.spokenPlace(of: row),
            isPart: row.part != nil,
            offersPart: offersPart,
            hasLostChapters: row.part?.hasLostChapters == true
        )
    }
}

/// A row and where it ends up, counted from 0 with the row itself taken out — the shared code's way of counting.
struct ReadingOrderMove: Equatable {
    let id: String
    let toIndex: Int
}

/// Where VoiceOver goes once the row it was on is gone.
enum ReadingOrderFocus: Hashable {
    case row(String)
    case addBooks
}

/// A place in the editor to bring into view. Counted, because the same place may be asked for twice running.
struct ReadingOrderReveal: Equatable {
    enum Place: Hashable {
        case name
        case row(String)
    }

    let place: Place
    let count: Int
}

extension [ReadingOrderRow] {
    /// What `onMove` asked for, or nil when the row stays put. SwiftUI counts `destination` before the row is taken
    /// out, so a row moving down lands one place earlier than it says.
    func move(fromOffsets source: IndexSet, toOffset destination: Int) -> ReadingOrderMove? {
        guard let from = source.first, indices.contains(from) else { return nil }
        let toIndex = destination > from ? destination - 1 : destination
        return toIndex == from ? nil : ReadingOrderMove(id: self[from].id, toIndex: toIndex)
    }

    /// The same, for a drag that began in this list and ended when it had become `now`: nil when the row has gone
    /// meanwhile. It lands after the book it was dropped behind, or the nearest above that is still there.
    func move(fromOffsets source: IndexSet, toOffset destination: Int, in now: [ReadingOrderRow]) -> ReadingOrderMove? {
        guard let dropped = move(fromOffsets: source, toOffset: destination),
              let from = now.firstIndex(where: { $0.id == dropped.id })
        else { return nil }
        let above = applying(dropped).prefix { $0.id != dropped.id }
        let others = now.filter { $0.id != dropped.id }
        let neighbour = others.lastIndex { other in above.contains { $0.id == other.id } }
        let toIndex = neighbour.map { $0 + 1 } ?? 0
        return toIndex == from ? nil : ReadingOrderMove(id: dropped.id, toIndex: toIndex)
    }

    /// The rows `onDelete` named, leaving out any that went meanwhile.
    func rows(at offsets: IndexSet) -> [ReadingOrderRow] {
        offsets.filter(indices.contains).map { self[$0] }
    }

    /// The rows after `move`, the numbers staying with the places.
    func applying(_ move: ReadingOrderMove) -> [ReadingOrderRow] {
        guard let from = firstIndex(where: { $0.id == move.id }) else { return self }
        var moved = self
        moved.insert(moved.remove(at: from), at: move.toIndex)
        return zip(self, moved).map { place, row in
            var row = row
            row.number = place.number
            return row
        }
    }

    /// The next row, else the one before, else the button that adds books.
    func focusAfterRemoving(_ id: String) -> ReadingOrderFocus {
        guard let index = firstIndex(where: { $0.id == id }) else { return .addBooks }
        let neighbour = indices.contains(index + 1) ? index + 1 : index - 1
        return indices.contains(neighbour) ? .row(self[neighbour].id) : .addBooks
    }
}

/// The name field's text, which is the screen's own until it is committed: on leaving the field, on Done, and before
/// the sheet closes.
struct ReadingOrderNameDraft: Equatable {
    private(set) var text = ""
    private var savedName = ""
    /// Typed in since it was last committed or last saved.
    private var isPending = false

    mutating func type(_ name: String) {
        guard name != text else { return }
        text = name
        isPending = true
    }

    /// The stored name is `name`. The field starts again only when that changes.
    mutating func saved(_ name: String) {
        guard name != savedName else { return }
        self = ReadingOrderNameDraft(text: name, savedName: name)
    }

    /// The name to save, or nil when there is nothing new to say.
    mutating func commit() -> String? {
        guard isPending else { return nil }
        isPending = false
        return text
    }
}

extension ReadingOrderNameDraft {
    private init(text: String, savedName: String) {
        self.text = text
        self.savedName = savedName
    }
}

/// Deleting the order: finding out who follows it, the question, then the wait while it goes.
struct ReadingOrderDeletion: Equatable {
    enum Step { case counting, asking, deleting }

    let step: Step
    let message: String
}

extension ReadingOrderDeletion {
    init(_ deletion: OrderDeletionUi, orderName: String) {
        let step: Step = if deletion.isDeleting {
            .deleting
        } else if case .counting = deletion.followers.sealedType() {
            .counting
        } else {
            .asking
        }
        self.init(
            step: step,
            message: ReadingOrderEditorText.deleteMessage(deletion.followers, orderName: orderName)
        )
    }
}

/// The books that could go in the order, under the series page's headings.
struct AddBooksList: Equatable {
    var isLoading = true
    /// The search that found them.
    var query = ""
    var groups: [AddBooksGroup] = []
    var selectedCount = 0
    /// Whether the connected server takes parts of books.
    var partsSupport = OptionAvailability.available
    /// What the search finds outside the series, or without a search what is chosen there; nil for neither.
    var restOfLibrary: RestOfLibrary?
    /// The search, or the series, has nothing to show, and the rest of the library neither.
    var hasNoMatches: Bool { !isLoading && groups.isEmpty && restOfLibrary?.hasSomethingToShow != true }
}

/// The books from outside the order's series, or why the connected server doesn't take them.
struct RestOfLibrary: Equatable {
    let support: OptionAvailability
    let books: [BookToAdd]

    var hasSomethingToShow: Bool { !support.isAvailable || !books.isEmpty }
}

struct AddBooksGroup: Identifiable, Hashable {
    let id: String
    /// "Mistborn › Mistborn Era 1", "Also in Cosmere", or nil for a series without sub-series.
    let title: String?
    let books: [BookToAdd]
}

struct BookToAdd: Identifiable, Hashable {
    let id: String
    let title: String
    /// "In the order · 2", "Book 3.5 · added at the end", "Book 4"; nil for an unnumbered book not chosen.
    let detail: String?
    /// In the order already, so it can't be chosen whole.
    let isInOrder: Bool
    /// Chosen, whole or in parts.
    let isSelected: Bool
    /// The parts chosen instead of the whole book, in order.
    var partNames: [String] = []
    /// It has chapters to choose parts from.
    var hasParts = false

    /// Whether to ask how much of it: once it is chosen, and always for a book in the order, which only parts are left
    /// of.
    var asksHowMuch: Bool { hasParts && (isSelected || isInOrder) }

    /// Whether a tap on its row does anything. Parts chosen of a book in the order can still be taken back.
    var canToggle: Bool { !isInOrder || isSelected }
}

extension AddBooksList {
    init(_ state: any AddBooksUiState) {
        guard case .ready(let readyType) = state.sealedType() else {
            self.init()
            return
        }
        let ready = readyType.value
        self.init(
            isLoading: false, query: ready.query, groups: ready.groups.map(AddBooksGroup.init),
            selectedCount: Int(ready.selectedCount),
            partsSupport: OptionAvailability(ready.partsSupport),
            restOfLibrary: ready.restOfLibrary.map { rest in
                RestOfLibrary(
                    support: OptionAvailability(rest.support),
                    books: rest.books.map { BookToAdd($0, isOutsideSeries: true) }
                )
            }
        )
    }
}

extension AddBooksGroup {
    init(_ group: AddBooksGroupUi) {
        let path = Array(group.path)
        let title = group.isAlsoIn ? path.last.map(SeriesHierarchyText.alsoIn) : SeriesHierarchyText.path(path)
        self.init(
            id: group.key,
            title: path.isEmpty ? nil : title,
            books: group.books.map { BookToAdd($0) }
        )
    }
}

extension BookToAdd {
    /// A book from outside the series says who wrote it and how long it is, where one of the series has its number.
    init(_ book: AddableBookUi, isOutsideSeries: Bool = false) {
        let isSelected = book.isSelected
        let place = ReadingOrderEditorText.bookToAdd(
            sequence: isOutsideSeries ? nil : book.sequence, numberInOrder: book.numberInOrder.map(Int.init),
            isSelected: isSelected
        )
        let origin = isOutsideSeries ? ReadingOrderEditorText.origin(of: BookRow(book.book)) : nil
        let detail = [origin, place].compactMap(\.self)
        self.init(
            id: book.book.id.value,
            title: book.book.title,
            detail: detail.isEmpty ? nil : detail.joined(separator: " · "),
            isInOrder: !book.isSelectable,
            isSelected: isSelected,
            partNames: Array(book.partNames),
            hasParts: book.hasParts
        )
    }
}
