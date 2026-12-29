import Testing
@testable import ListenUpTV

@Suite("LibraryListPage")
struct LibraryListPageTests {
    /// "Nothing here" during the first sync would be a lie.
    @Test func anEmptyLibraryIsCalledEmptyOnlyOnceTheSyncIsDone() {
        #expect(LibraryListPage(hasRows: false, isLibraryEmpty: true, isArriving: true) == .arriving)
        #expect(LibraryListPage(hasRows: false, isLibraryEmpty: true, isArriving: false) == .empty)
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
