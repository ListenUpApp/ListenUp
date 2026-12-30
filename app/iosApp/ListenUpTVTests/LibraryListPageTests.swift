import Testing
@testable import ListenUpTV

@Suite("LibraryListPage")
struct LibraryListPageTests {
    /// "Nothing here" during the first sync would be a lie.
    @Test func anEmptyLibraryIsCalledEmptyOnlyOnceTheSyncIsDone() {
        #expect(LibraryListPage(hasRows: false, isLibraryEmpty: true, isArriving: true) == .arriving)
        #expect(LibraryListPage(hasRows: false, isLibraryEmpty: true, isArriving: false) == .empty)
    }

    @Test func withoutTheServerAnEmptyLibraryIsNotCalledEmpty() {
        #expect(
            LibraryListPage(hasRows: false, isLibraryEmpty: true, isArriving: true, isServerGone: true) == .unreachable
        )
        #expect(
            LibraryListPage(hasRows: false, isLibraryEmpty: true, isArriving: false, isServerGone: true) == .unreachable
        )
        #expect(
            LibraryListPage(hasRows: true, isLibraryEmpty: false, isArriving: true, isServerGone: true) == .rows
        )
    }

    @Test(arguments: [LibraryListPage.arriving, .unreachable, .empty, .nothingHere, .failed("No.")])
    func somebodySignedOutIsToldInPlaceOfAPageWithNothingOnIt(page: LibraryListPage) {
        #expect(page.seen(isSignedOut: true) == .signedOut)
        #expect(page.seen(isSignedOut: false) == page)
    }

    /// Their books are still here to look at, and the line at the top has the way back in.
    @Test(arguments: [LibraryListPage.rows, .noMatch])
    func aGridStaysForSomebodySignedOut(page: LibraryListPage) {
        #expect(page.seen(isSignedOut: true) == page)
    }

    @Test func rowsAreShownWhileMoreArrive() {
        #expect(LibraryListPage(hasRows: true, isLibraryEmpty: false, isArriving: true) == .rows)
    }

    /// A library with books but no series isn't an empty library.
    @Test func booksWithoutASeriesAreNotAnEmptyLibrary() {
        #expect(LibraryListPage(hasRows: false, isLibraryEmpty: false, isArriving: false) == .nothingHere)
    }

    /// The way out of a choice that nothing matches is the choice itself, even while books still arrive.
    @Test func aChoiceThatNothingMatchesStaysInReach() {
        #expect(
            LibraryListPage(hasRows: false, isLibraryEmpty: false, isArriving: true, isFiltered: true) == .noMatch
        )
        #expect(
            LibraryListPage(hasRows: false, isLibraryEmpty: true, isArriving: false, isFiltered: true) == .empty
        )
    }
}
