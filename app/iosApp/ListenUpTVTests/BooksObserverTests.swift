import Testing
@testable import ListenUpTV

@Suite("BooksObserver")
struct BooksObserverTests {
    /// "Nothing here" during the first sync would be a lie.
    @Test func anEmptyLibraryIsCalledEmptyOnlyOnceTheSyncIsDone() {
        #expect(BooksObserver.page(hasBooks: false, isArriving: true) == .arriving)
        #expect(BooksObserver.page(hasBooks: false, isArriving: false) == .empty)
    }

    @Test func booksAreShownWhileMoreArrive() {
        #expect(BooksObserver.page(hasBooks: true, isArriving: true) == .books)
    }
}
