import Testing
@testable import ListenUpTV

@Suite("BooksPage")
struct BooksPageTests {
    private func book(_ id: String, _ state: LibraryCardState? = nil) -> PlacedBook {
        PlacedBook(
            book: BookRow(id: id, title: id, authorNames: "", hasDocuments: false, coverPath: nil), line: nil,
            state: state
        )
    }

    private let finished = LibraryCardState.finished(durationMs: 1)

    @Test func itBeginsOnTheBookToHearNext() {
        let page = BooksPage(title: "Holmes", books: [book("1"), book("2"), book("3")], next: "2")
        #expect(page.startId == "2")
    }

    /// Nobody says which of an author's books is next.
    @Test func otherwiseItBeginsOnTheFirstThatIsNotFinished() {
        #expect(BooksPage(title: "Doyle", books: [book("1", finished), book("2")]).startId == "2")
        #expect(BooksPage(title: "Doyle", books: [book("1", finished), book("2", finished)]).startId == "1")
        #expect(BooksPage(title: "Doyle", books: []).startId == nil)
    }

    /// The next book may be hidden from them.
    @Test func aNextBookThatIsNotOnThePageIsPassedOver() {
        #expect(BooksPage(title: "Holmes", books: [book("1", finished), book("2")], next: "9").startId == "2")
    }

    /// An order may hold a book twice. The grid can't, and the count shouldn't.
    @Test func aBookIsListedAndCountedOnce() {
        let page = BooksPage(title: "Holmes", books: [book("1", finished), book("2"), book("1", finished)])
        #expect(page.books.map(\.id) == ["1", "2"])
        #expect(page.finishedCount == 1)
    }

    private let fenwick = ContributorCard(id: "fenwick", name: "Odile Fenwick", bookCount: nil)

    /// Nothing would ever arrive, and nothing else would say so.
    @Test func somebodyWhoDidNothingHereHasNoBooks() {
        let state = BooksPageState.ofPerson(fenwick, hasRole: false, books: nil, failure: nil)
        #expect(state == .ready(BooksPage(title: "Odile Fenwick", person: fenwick, books: [])))
    }

    @Test func somebodysBooksAreWaitedForOnceItIsKnownWhatTheyDid() {
        #expect(BooksPageState.ofPerson(nil, hasRole: false, books: nil, failure: nil) == .loading)
        #expect(BooksPageState.ofPerson(fenwick, hasRole: true, books: nil, failure: nil) == .loading)
        #expect(BooksPageState.ofPerson(fenwick, hasRole: true, books: nil, failure: "No.") == .failed("No."))
        let page = BooksPage(title: "Odile Fenwick", person: fenwick, books: [book("1")])
        #expect(BooksPageState.ofPerson(fenwick, hasRole: true, books: page, failure: nil) == .ready(page))
    }

    @Test func theLineNamesTheSeriesOnlyWhereThePageDoesNot() {
        #expect(PlacedBook.line(number: "2", series: nil) == "Book 2")
        #expect(PlacedBook.line(number: "2", series: "Holmes") == "Book 2 · Holmes")
        #expect(PlacedBook.line(number: nil, series: "Holmes") == "Holmes")
        #expect(PlacedBook.line(number: nil, series: nil) == nil)
    }

    @Test func howManyAreFinishedIsSaidOnceOneIs() {
        #expect(BookCountWords.line(books: 9, finished: 1) == "9 Books · 1 Finished")
        #expect(BookCountWords.line(books: 1, finished: 0) == "1 Book")
    }
}
