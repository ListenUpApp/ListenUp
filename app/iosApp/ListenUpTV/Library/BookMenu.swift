import Foundation
import ListenupContract
import SwiftUI
@preconcurrency import Shared

/// What the menu of one book offers beyond the book itself.
struct BookMenuFacts: Equatable {
    struct Author: Identifiable, Equatable {
        let id: String
        let name: String
    }

    let bookId: String
    let action: BookPage.Action
    let seriesId: String?
    let authors: [Author]
}

/// One line of a book's menu.
enum BookMenuItem: Hashable {
    case play(BookPage.Action)
    case goToBook
    case goToSeries(String)
    case goToAuthor(String)
    /// More than one wrote it, so which of them is asked first.
    case chooseAuthor
    case addToShelf

    /// - Parameter facts: Nil until they are known. What needs none of them is offered at once.
    static func items(_ facts: BookMenuFacts?) -> [BookMenuItem] {
        guard let facts else { return [.goToBook, .addToShelf] }
        var items: [BookMenuItem] = facts.action == .unavailable ? [] : [.play(facts.action)]
        items.append(.goToBook)
        if let seriesId = facts.seriesId { items.append(.goToSeries(seriesId)) }
        switch facts.authors.count {
        case 0: break
        case 1: items.append(.goToAuthor(facts.authors[0].id))
        default: items.append(.chooseAuthor)
        }
        items.append(.addToShelf)
        return items
    }
}

/// Knows the book in focus, for the menu that holding the click opens. One serves every cover in the library.
@Observable
final class BookMenuObserver {
    /// Focus passes over covers on its way. Only one it rests on is looked up, and holding the click takes longer.
    private static let rest: Duration = .milliseconds(150)

    /// How often a book's shelves were open, for a shelf's own page: the book may have been taken off it.
    private(set) var shelfVisits = 0

    private var facts: BookMenuFacts?
    private let viewModel: BookDetailViewModel
    private let bridge = FlowBridge()

    init(viewModel: BookDetailViewModel = KoinHelper.shared.getBookDetailViewModel()) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] state in
            guard case .ready(let ready) = state.sealedType() else { return }
            let next = BookMenuFacts(ready.value)
            if next != self?.facts { self?.facts = next }
        }
    }

    /// What is known of a book, if it is the one that was last looked up.
    func facts(of bookId: String) -> BookMenuFacts? { facts?.bookId == bookId ? facts : nil }

    func leaveShelves() { shelfVisits += 1 }

    func rest(on bookId: String) async {
        try? await Task.sleep(for: Self.rest)
        if !Task.isCancelled { viewModel.loadBook(bookId: bookId) }
    }
}

extension View {
    /// Holding the click on a book's cover opens its menu. Everything in it can be reached without it.
    /// - Parameter playPart: Plays the part of the book the cover stands for, in place of the book.
    func bookMenu(_ book: BookRow, playPart: (() -> Void)? = nil) -> some View {
        modifier(BookMenu(book: book, playPart: playPart))
    }
}

private struct BookMenu: ViewModifier {
    let book: BookRow
    let playPart: (() -> Void)?

    @Environment(BookMenuObserver.self) private var observer
    @Environment(LibraryPlaces.self) private var places
    @FocusState private var isFocused: Bool
    @State private var isAddingToShelf = false
    @State private var wash = CoverWash()

    func body(content: Content) -> some View {
        content
            .focused($isFocused)
            .task(id: isFocused) { if isFocused { await observer.rest(on: book.id) } }
            .contextMenu {
                ForEach(BookMenuItem.items(observer.facts(of: book.id)), id: \.self) { row($0) }
            }
            .fullScreenCover(isPresented: $isAddingToShelf, onDismiss: observer.leaveShelves) {
                ShelvesPage(book: book, wash: wash.colour).task { await wash.follow(book) }
            }
    }

    @ViewBuilder
    private func row(_ item: BookMenuItem) -> some View {
        switch item {
        case .play(let action):
            if let playPart {
                Button(BookPage.Action.play.words, systemImage: "play.fill", action: playPart)
            } else {
                Button(action.words, systemImage: "play.fill") { TelevisionPlayer.current.play(book.id) }
            }
        case .goToBook:
            Button(String(localized: "player.np_go_to_book_ios"), systemImage: "book.closed.fill") {
                places.open(.book(book.id))
            }
        case .goToSeries(let id):
            Button(String(localized: "player.np_go_to_series_ios"), systemImage: "square.stack.fill") {
                places.open(.series(id))
            }
        case .goToAuthor(let id):
            Button(String(localized: "player.go_to_author_ios"), systemImage: "person.fill") { openAuthor(id) }
        case .chooseAuthor:
            Menu(String(localized: "player.go_to_author_multiple_ios"), systemImage: "person.fill") {
                ForEach(observer.facts(of: book.id)?.authors ?? []) { author in
                    Button(author.name) { openAuthor(author.id) }
                }
            }
        case .addToShelf:
            Button(String(localized: "library.menu_add_to_shelf_ios"), systemImage: "plus") { isAddingToShelf = true }
        }
    }

    private func openAuthor(_ id: String) { places.open(.contributor(id, role: "author")) }
}

private extension BookPage.Action {
    var words: String {
        switch self {
        case .play, .unavailable: String(localized: "book.detail_play_ios")
        case .resume: String(localized: "book.detail_resume_ios")
        case .listenAgain: String(localized: "book.detail_listen_again_ios")
        }
    }
}

// MARK: - From the shared types

private extension BookMenuFacts {
    init(_ ready: BookDetailUiStateReady) {
        self.init(
            bookId: ready.book.idString, action: BookPage.Action(ready.primaryAction),
            seriesId: ready.seriesPaths.first?.seriesId,
            authors: ready.book.authors.map { Author(id: $0.id, name: $0.name) }
        )
    }
}
