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
        hasSubSeries: Bool = true, isOnline: Bool = true, deletion: OrderDeletionUi? = nil,
        editing: any FeatureAvailability = FeatureAvailabilityAvailable.shared,
        partsSupport: any FeatureAvailability = FeatureAvailabilityAvailable.shared, dividable: Set<BookId> = []
    ) -> any ReadingOrderEditorUiState {
        ReadingOrderEditorUiStateReady(
            name: name, nameError: nameError, seriesName: "Cosmere", hasSubSeries: hasSubSeries, rows: rows,
            liftedEntryId: nil, isOnline: isOnline, deletion: deletion, editing: editing,
            partsSupport: partsSupport, dividableBooks: dividable
        )
    }

    static func deletion(_ followers: any OrderFollowersUi, isDeleting: Bool = false) -> OrderDeletionUi {
        OrderDeletionUi(followers: followers, isDeleting: isDeleting)
    }

    static func book(
        _ id: String, _ title: String, sequence: String? = nil, numberInOrder: Int32? = nil, isSelected: Bool = false,
        partNames: [String] = [], hasParts: Bool = false
    ) -> AddableBookUi {
        AddableBookUi(
            book: libraryBook(id, title: title), sequence: sequence, numberInOrder: numberInOrder,
            isSelected: isSelected, partNames: partNames, hasParts: hasParts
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
        _ groups: [AddBooksGroupUi] = groups, query: String = "", selected: Int32 = 1, selectedParts: Int32 = 0,
        partsSupport: any FeatureAvailability = FeatureAvailabilityAvailable.shared,
        restOfLibrary: RestOfLibraryUi? = nil
    ) -> any AddBooksUiState {
        AddBooksUiStateReady(
            seriesName: "Cosmere", query: query, groups: groups, selectedCount: selected,
            selectedParts: selectedParts, partsSupport: partsSupport, restOfLibrary: restOfLibrary
        )
    }

    /// An observer showing `state`, whose every request of the shared code goes to `edits`.
    static func observer(
        _ state: any ReadingOrderEditorUiState = ready(), edits: RecordedEdits = RecordedEdits(),
        books: [any AddBooksUiState] = [], announce: @escaping @MainActor (String) -> Void = { _ in }
    ) -> ReadingOrderEditorObserver {
        let observer = ReadingOrderEditorObserver(
            editing: edits,
            states: ListedEvents(events: [any ReadingOrderEditorUiState]()),
            events: ListedEvents(events: [any ReadingOrderEditorEvent]()),
            books: { ListedEvents(events: books) },
            announce: announce
        )
        observer.apply(state)
        return observer
    }
}

/// Stands where the shared ViewModel does and writes down what it is asked, in order.
final class RecordedEdits: ReadingOrderEditing {
    enum Call: Equatable {
        case commitName(String), commitNameOnLeaving(String), finish(String), clearNameError
        case move(String, to: Int32), moveUp(String), moveDown(String), moveToTop(String), moveToBottom(String)
        case remove(String), undo(ObjectIdentifier)
        case search(String), toggle(String), whole(String), addSelected, clearPicker
        case chooser(ChooserCall), undoParts(ObjectIdentifier)
        case openDelete, dismissDelete, confirmDelete
    }

    enum ChooserCall: Equatable {
        case openForRow(String), openForBook(String), close, done
        case toggleStory(Int), selectAll(Bool), takeBookOut(Bool), chapters, stories
        case search(String), pick(Int), marker(PartChooserEnd), rename(String)

        init(_ event: any PartChooserEvent) {
            self = switch event.sealedType() {
            case .openForRow(let type): .openForRow(type.value.entryId)
            case .openForBook(let type): .openForBook(type.value.bookId)
            case .toggleStory(let type): .toggleStory(Int(type.value.index))
            case .selectAllStories(let type): .selectAll(type.value.isChosen)
            case .takeBookOut(let type): .takeBookOut(type.value.leaves)
            case .chooseChapters: .chapters
            case .chooseStories: .stories
            case .changeQuery(let type): .search(type.value.query)
            case .pickChapter(let type): .pick(Int(type.value.index))
            case .moveMarker(let type): .marker(type.value.end == PartEnd.First ? .first : .last)
            case .rename(let type): .rename(type.value.name)
            case .done: .done
            case .close: .close
            }
        }
    }

    private(set) var calls: [Call] = []

    func commitName(name: String) { calls.append(.commitName(name)) }
    func commitNameOnLeaving(name: String) { calls.append(.commitNameOnLeaving(name)) }
    func finish(name: String) { calls.append(.finish(name)) }
    func clearNameError() { calls.append(.clearNameError) }
    func moveEntry(entryId: String, toIndex: Int32) { calls.append(.move(entryId, to: toIndex)) }
    func moveUp(entryId: String) { calls.append(.moveUp(entryId)) }
    func moveDown(entryId: String) { calls.append(.moveDown(entryId)) }
    func moveToTop(entryId: String) { calls.append(.moveToTop(entryId)) }
    func moveToBottom(entryId: String) { calls.append(.moveToBottom(entryId)) }
    func removeEntry(entryId: String) { calls.append(.remove(entryId)) }
    func undoRemove(token: RemovedBookToken) { calls.append(.undo(ObjectIdentifier(token))) }
    func changeBookQuery(query: String) { calls.append(.search(query)) }
    func toggleBook(bookId: String) { calls.append(.toggle(bookId)) }
    func chooseWholeBook(bookId: String) { calls.append(.whole(bookId)) }
    func onPartChooserEvent(event: any PartChooserEvent) { calls.append(.chooser(ChooserCall(event))) }
    func undoPartsAdded(token: PartsAddedToken) { calls.append(.undoParts(ObjectIdentifier(token))) }
    func addSelectedBooks() { calls.append(.addSelected) }
    func clearBookPicker() { calls.append(.clearPicker) }
    func openDelete() { calls.append(.openDelete) }
    func dismissDelete() { calls.append(.dismissDelete) }
    func confirmDelete() { calls.append(.confirmDelete) }
}
