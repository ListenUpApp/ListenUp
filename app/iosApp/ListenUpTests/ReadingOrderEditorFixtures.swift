import ListenupContract
import Shared
@testable import ListenUp

/// The reading-order editor over a small Cosmere, as the shared ViewModel states it.
enum ReadingOrderEditorFixture {
    static let rows = [
        SeriesOrderFixture.row(1, SeriesOrderFixture.elantris, series: "Elantris"),
        SeriesOrderFixture.row(2, SeriesOrderFixture.finalEmpire, sequence: "1"),
        SeriesOrderFixture.row(3, SeriesOrderFixture.heroOfAges, sequence: "3"),
        SeriesOrderFixture.row(4, SeriesOrderFixture.warbreaker, series: "Cosmere", isAlsoIn: true)
    ]

    static let nameTaken = ReadingOrderErrorNameAlreadyExists(correlationId: nil, debugInfo: nil)

    static func ready(
        name: String = "Ultimate Read Order", nameError: (any AppError)? = nil, rows: [OrderedBookRow] = rows,
        hasSubSeries: Bool = true, isOnline: Bool = true, deletion: OrderDeletionUi? = nil
    ) -> any ReadingOrderEditorUiState {
        ReadingOrderEditorUiStateReady(
            name: name, nameError: nameError, seriesName: "Cosmere", hasSubSeries: hasSubSeries, rows: rows,
            liftedEntryId: nil, isOnline: isOnline, deletion: deletion
        )
    }

    static func deletion(_ followers: any OrderFollowersUi, isDeleting: Bool = false) -> OrderDeletionUi {
        OrderDeletionUi(followers: followers, isDeleting: isDeleting)
    }

    static func book(
        _ id: String, _ title: String, sequence: String? = nil, numberInOrder: Int32? = nil, isSelected: Bool = false
    ) -> AddableBookUi {
        AddableBookUi(
            book: libraryBook(id, title: title), sequence: sequence, numberInOrder: numberInOrder,
            isSelected: isSelected
        )
    }

    static func group(
        _ path: [String], isAlsoIn: Bool = false, _ books: [AddableBookUi]
    ) -> AddBooksGroupUi {
        AddBooksGroupUi(key: path.joined(separator: "/"), path: path, isAlsoIn: isAlsoIn, books: books)
    }

    /// The board's list: one book in the order already, one chosen, the rest free.
    static let groups = [
        group(["Mistborn", "Mistborn Era 1"], [
            book("fe", "The Final Empire", sequence: "1", numberInOrder: 2),
            book("sh", "Secret History", sequence: "3.5", isSelected: true)
        ]),
        group(["Mistborn", "Mistborn Era 2"], [book("lm", "The Lost Metal", sequence: "4")]),
        group(["The Stormlight Archive"], [
            book("ed", "Edgedancer", sequence: "2.5"), book("row", "Rhythm of War", sequence: "4")
        ]),
        group(["Cosmere"], isAlsoIn: true, [book("es", "The Emperor's Soul")])
    ]

    static func addBooks(
        _ groups: [AddBooksGroupUi] = groups, query: String = "", selected: Int32 = 1
    ) -> any AddBooksUiState {
        AddBooksUiStateReady(seriesName: "Cosmere", query: query, groups: groups, selectedCount: selected)
    }

    /// An observer showing `state`, over a ViewModel whose order does not exist.
    static func observer(
        _ state: any ReadingOrderEditorUiState = ready(), announce: @escaping @MainActor (String) -> Void = { _ in }
    ) -> ReadingOrderEditorObserver {
        let observer = ReadingOrderEditorObserver(
            viewModel: Dependencies.shared.createReadingOrderEditorViewModel(orderId: "ultimate"),
            states: ListedEvents(events: [any ReadingOrderEditorUiState]()),
            events: ListedEvents(events: [any ReadingOrderEditorEvent]()),
            announce: announce
        )
        observer.apply(state)
        return observer
    }
}
