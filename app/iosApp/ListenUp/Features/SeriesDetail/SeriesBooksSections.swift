import SwiftUI

/// The series page's books, under a heading that says — and changes — the order they are listed in.
///
/// Series order groups them under each sub-series on a parent page, then "Also in {series}"; a series without
/// sub-series has one flat list that can be reversed. Publication order and a user-made order are one list each, the
/// last followed by the books outside it.
struct SeriesBooksSections: View {
    let observer: SeriesDetailObserver

    @Environment(\.presentShellSheet) private var presentShellSheet
    @State private var isReversed = false
    @State private var showsAllOrders = false
    @State private var isExplainingMaking = false

    private var order: SeriesOrderPage { observer.order }

    var body: some View {
        if headingStandsAlone {
            Section {
                if order.isOffered, let note = order.fullOrderNote { FullOrderNoteRows(note: note) }
                if let note = observer.making.newBooks {
                    NewBooksNoteRows(note: note) { edit(note.orderId) }
                }
            } header: {
                heading
            }
        }
        switch order.listing {
        case .sections where observer.isGrouped: groups
        case .sections: flatList
        case .byPublication(let books): publicationList(books)
        case .numbered(let numbered): numberedList(numbered)
        }
    }

    /// The heading sits on the list it names, unless something comes between them: a note about the order, a parent
    /// page's own groups, or no list at all.
    private var headingStandsAlone: Bool {
        switch order.listing {
        case .sections: observer.isGrouped
        case .byPublication: false
        case .numbered(let numbered):
            order.fullOrderNote != nil || observer.making.newBooks != nil || numbered.books.isEmpty
        }
    }

    private var heading: some View {
        SeriesBooksHeader(
            title: String(localized: usesShortTitle ? "series.books" : "series.books_header"),
            count: observer.bookCount,
            order: order,
            isReversed: canReverse ? $isReversed : nil,
            actions: SeriesOrderActions(
                choose: { observer.chooseOrder($0) },
                showAll: { showsAllOrders = true },
                makeNew: observer.making.isOffered ? { observer.openNewOrder() } : nil,
                makingAvailability: observer.making.availability,
                explainMaking: { isExplainingMaking = true },
                edit: edit
            )
        )
        .sheet(isPresented: $showsAllOrders) {
            SeriesOrderListSheet(order: order, onChoose: { observer.chooseOrder($0) })
        }
        .serverSupportSheet(
            .readingOrderEditing, observer.making.availability, isPresented: $isExplainingMaking
        )
    }

    private func edit(_ orderId: String) { presentShellSheet(.readingOrderEdit(orderId: orderId)) }

    /// "Books" beside the switcher and on a parent page; "Books in series" where it has the line to itself.
    private var usesShortTitle: Bool { observer.isGrouped || order.isOffered }

    private var canReverse: Bool { order.listing == .sections && !observer.isGrouped }

    // MARK: - Series order

    private var groups: some View {
        ForEach(observer.bookGroups) { group in
            Section {
                if group.isCollapsed {
                    // A folded group (a finished sub-series starts this way) expands in place.
                    Button(SeriesHierarchyText.showAll(group.bookCount)) { observer.toggleGroup(group.seriesId) }
                } else {
                    ForEach(group.books) { bookRow($0, eyebrow: bookNumber($0)) }
                }
            } header: {
                SeriesGroupHeader(group: group) { observer.toggleGroup(group.seriesId) }
            }
        }
    }

    private var flatList: some View {
        Section {
            ForEach(isReversed ? observer.books.reversed() : observer.books) { bookRow($0, eyebrow: bookNumber($0)) }
        } header: {
            heading
        }
    }

    /// "Book 3": `book.sequence` is its number in the series it is listed under.
    private func bookNumber(_ book: BookRow) -> String? {
        guard let sequence = book.sequence, !sequence.isEmpty else { return nil }
        return String(localized: .seriesBookNumber(sequence))
    }

    // MARK: - The other orders

    private func publicationList(_ books: [DatedBook]) -> some View {
        Section {
            ForEach(books) { bookRow($0.book, eyebrow: SeriesOrderText.year($0.year)) }
        } header: {
            heading
        }
    }

    @ViewBuilder
    private func numberedList(_ numbered: NumberedOrder) -> some View {
        if !numbered.books.isEmpty {
            Section {
                ForEach(numbered.books) { entryRow($0) }
            } header: {
                if !headingStandsAlone { heading }
            }
        }
        if !numbered.notInOrder.isEmpty {
            Section {
                if numbered.isNotInOrderCollapsed {
                    Button(SeriesHierarchyText.showAll(numbered.notInOrder.count)) { observer.toggleNotInOrder() }
                } else {
                    ForEach(numbered.notInOrder) { book in
                        openingBook(book, SeriesOrderedBookRow(
                            book: book,
                            number: nil,
                            place: DurationFormatting.hoursMinutes(ms: book.duration),
                            progress: observer.progress(for: book.id),
                            isFinished: observer.isFinished(book.id),
                            isNext: isNextOutsideOrder(book)
                        ))
                    }
                }
            } header: {
                NotInOrderHeader(numbered: numbered) { observer.toggleNotInOrder() }
            }
        }
    }

    // MARK: - Rows

    /// One book: the row opens it, its button plays it.
    private func bookRow(_ book: BookRow, eyebrow: String?) -> some View {
        NavigationLink(value: BookDestination(id: book.id)) {
            seriesBookRow(book, eyebrow: eyebrow, onPlayTapped: { observer.playBook(book.id) })
        }
        .bookContextMenu(bookId: book.id, selection: nil) {
            seriesBookRow(book, eyebrow: eyebrow, onPlayTapped: {})
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, Spacing.s)
        }
    }

    private func seriesBookRow(_ book: BookRow, eyebrow: String?, onPlayTapped: @escaping () -> Void) -> SeriesBookRow {
        SeriesBookRow(
            book: book,
            eyebrow: eyebrow,
            progress: observer.progress(for: book.id),
            isFinished: observer.isFinished(book.id),
            isPlaying: observer.isPlaying(book.id),
            onPlayTapped: onPlayTapped
        )
    }

    /// Continue resumes `book` itself, and not a part of it that the order has.
    private func isNextOutsideOrder(_ book: BookRow) -> Bool {
        book.id == observer.resumeTarget && observer.resume?.partEntryId == nil
    }

    /// One place of a user-made order: a book opens its page, a part of one its sheet.
    @ViewBuilder
    private func entryRow(_ entry: NumberedBook) -> some View {
        let progress = observer.entryProgress[entry.id]
        let row = SeriesOrderedBookRow(
            book: entry.book,
            partName: entry.isPart ? entry.title : nil,
            number: entry.number,
            place: entry.place,
            spokenPlace: entry.spokenPlace,
            progress: progress?.listening,
            isFinished: progress == .finished,
            // By number, not by book: an order may hold the book Continue resumes twice.
            isNext: observer.resume?.order?.number == entry.number
        )
        if entry.isPart {
            openingPart(entry, row)
        } else {
            openingBook(entry.book, row)
        }
    }

    /// The row opens the part's sheet, which plays it. A long press plays it at once.
    private func openingPart(_ entry: NumberedBook, _ row: SeriesOrderedBookRow) -> some View {
        Button { observer.openPart(entry.id) } label: {
            row.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .listRowBackground(background(isNext: row.isNext))
        .contextMenu {
            Button(String(localized: "common.play"), systemImage: "play.fill") {
                observer.partStarter.play(entry.id, of: entry.book.title)
            }
        }
    }

    /// The row opens the book, its context menu plays it.
    private func openingBook(_ book: BookRow, _ row: SeriesOrderedBookRow) -> some View {
        NavigationLink(value: BookDestination(id: book.id)) { row }
            .accessibilityElement(children: .combine)
            .listRowBackground(background(isNext: row.isNext))
            .bookContextMenu(bookId: book.id, selection: nil) {
                row.padding(.horizontal, Spacing.m).padding(.vertical, Spacing.s)
            }
    }

    private func background(isNext: Bool) -> some View {
        Color.luSurface2.overlay(isNext ? Color.luTint.opacity(0.08) : Color.clear)
    }
}

/// A section title — "Sub-series (4)", "Books (23)" — that the rotor lists as a heading.
struct SeriesSectionTitle: View {
    let title: String
    let total: Int

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title)
                .font(.title2.bold())
                .foregroundStyle(.primary)
                .accessibilityAddTraits(.isHeader)
            if total > 0 {
                Text("(\(total))")
                    .font(.title2)
                    .foregroundStyle(.secondary)
            }
        }
        .textCase(nil)
    }
}
