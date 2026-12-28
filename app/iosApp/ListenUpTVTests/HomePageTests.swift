import Testing
@testable import ListenUpTV

@Suite("Home")
struct HomePageTests {
    private func card(_ id: String) -> HomeCard {
        HomeCard(book: BookRow(id: id, title: id, authorNames: "", hasDocuments: false, coverPath: nil))
    }

    /// Everything has arrived, and there is nothing in it.
    private func sources(_ listening: HomeSources.Listening = .init()) -> HomeSources {
        HomeSources(listening: .ready(listening), fresh: .ready([]), recent: .ready([]), others: .ready([]))
    }

    private func rows(_ page: HomePage) -> [HomeRow.Kind] {
        if case .rows(let rows, _) = page { rows.map(\.kind) } else { [] }
    }

    private func firstRow(_ page: HomePage) -> [String] {
        if case .rows(let rows, _) = page, case .books(let books)? = rows.first?.content { books.map(\.id) } else { [] }
    }

    @Test func everyRowStandsInItsPlace() {
        var all = sources(.init(
            inProgress: [card("a")], upNext: [card("b")],
            shelves: [HomeShelf(id: "s", name: "Rainy evenings", bookCount: 1, covers: [])]
        ))
        all.recent = .ready([card("c")])
        all.others = .ready([card("d")])
        #expect(rows(HomePage(all)) == [.continueListening, .upNext, .recentlyAdded, .shelves, .others])
    }

    @Test func aRowWithNothingInItIsNotThere() {
        #expect(rows(HomePage(sources(.init(inProgress: [card("a")])))) == [.continueListening])
    }

    @Test func whatFollowsAFinishedBookComesFirst() {
        #expect(firstRow(HomePage(sources(.init(inProgress: [card("a")], next: card("b"))))) == ["b", "a"])
    }

    @Test func aFollowingBookAlreadyStartedIsShownOnce() {
        let listening = HomeSources.Listening(inProgress: [card("a"), card("b")], next: card("b"))
        #expect(firstRow(HomePage(sources(listening))) == ["a", "b"])
    }

    @Test func upNextLeavesOutWhatTheFirstRowShows() {
        let listening = HomeSources.Listening(inProgress: [card("a")], next: card("b"), upNext: [card("b")])
        #expect(rows(HomePage(sources(listening))) == [.continueListening])
    }

    @Test func withNothingStartedItOffersSomethingNew() {
        var all = sources(.init(candidate: card("b")))
        all.fresh = .ready([card("a"), card("b")])
        #expect(rows(HomePage(all)) == [.somethingNew])
        #expect(firstRow(HomePage(all)) == ["b", "a"])
    }

    @Test func withNothingStartedItWaitsForWhatIsNew() {
        var all = sources()
        all.fresh = .loading
        #expect(HomePage(all) == .loading)
    }

    @Test func aStartedBookWaitsForNothingElse() {
        var all = sources(.init(inProgress: [card("a")]))
        all.fresh = .loading
        all.recent = .loading
        #expect(rows(HomePage(all)) == [.continueListening])
    }

    @Test func anArrivingLibraryShowsWhatIsHere() {
        var all = sources(.init(isArriving: true, arrived: .init(books: 3, total: 9)))
        all.recent = .ready([card("a")])
        #expect(HomePage(all) == .arriving(.init(books: 3, total: 9), soFar: HomeRow(.soFar, .books([card("a")]))))
    }

    @Test func nothingAtAllIsAnEmptyLibrary() {
        #expect(HomePage(sources()) == .empty)
    }

    /// Their books may well be there: calling the library empty, or offering something new, would be wrong.
    @Test func listeningThatCouldNotLoadIsSaid() {
        var all = sources(.init(notice: .listeningNotLoaded))
        all.fresh = .ready([card("a")])
        #expect(HomePage(all) == .rows([], notice: .listeningNotLoaded))
    }

    @Test func aFailureSaysWhy() {
        #expect(HomePage(HomeSources(listening: .failed, failure: "No.")) == .failed("No."))
    }
}
