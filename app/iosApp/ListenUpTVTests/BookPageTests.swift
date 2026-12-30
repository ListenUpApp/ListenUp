import Testing
@testable import ListenUpTV

@Suite("A book's page")
struct BookPageTests {
    private func book(_ id: String) -> BookRow {
        BookRow(id: id, title: id, authorNames: "", hasDocuments: false, coverPath: nil)
    }

    private func others(isFinished: Bool, of id: String = "b") -> [String] {
        SeriesOfBook.others(than: id, in: ["a", "b", "c"].map(book), isFinished: isFinished).map(\.id)
    }

    @Test func theRestOfTheSeriesStaysInOrder() {
        #expect(others(isFinished: false) == ["a", "c"])
    }

    @Test func afterAFinishedBookTheNextOneComesFirst() {
        #expect(others(isFinished: true) == ["c", "a"])
    }

    @Test func aBookTheSeriesDoesNotHaveYetHidesNone() {
        #expect(others(isFinished: true, of: "z") == ["a", "b", "c"])
    }

    @Test func theTotalIsOnlySaidWhenEveryNumberFits() {
        #expect(SeriesOfBook.total(numbers: ["1", "2", "3"]) == 3)
        #expect(SeriesOfBook.total(numbers: ["1", "2.5"]) == nil)
        #expect(SeriesOfBook.total(numbers: ["1", nil]) == nil)
        #expect(SeriesOfBook.total(numbers: ["1", "7"]) == nil)
        #expect(SeriesOfBook.total(numbers: []) == nil)
    }

    @Test func theBookPlaysOnceWhenTheServerIsFound() {
        var search = ServerSearch()
        let beforeTheClick = search.found()
        search.begin()
        let once = search.found()
        let twice = search.found()
        #expect(!beforeTheClick)
        #expect(once)
        #expect(!twice)
    }

    @Test func anotherClickStartsTheTimeAgain() {
        var search = ServerSearch()
        search.begin()
        let first = search.clicks
        search.begin()
        #expect(search.clicks != first)
        #expect(search.isLooking)
    }

    @Test func onceThePageSaysThereIsNoServerNothingIsLeftOfTheClick() {
        var search = ServerSearch()
        search.begin()
        search.end()
        let isFound = search.found()
        #expect(!search.isLooking)
        #expect(!isFound)
    }

    @Test func aBookDoesNotInterruptWhatTheyWentOnTo() {
        var search = ServerSearch()
        search.begin()
        search.moveOn()
        let isFound = search.found()
        #expect(search.isLooking)
        #expect(!isFound)
    }

    private func page(_ action: BookPage.Action) -> BookPage {
        BookPage(
            book: book("a"), durationMs: 1, narrators: nil, narratedByAi: false, series: nil, about: nil, year: nil,
            progress: nil, leftMs: nil, isFinished: false, action: action, chapters: []
        )
    }

    @Test func withoutTheServerTheFirstButtonAsksAgain() {
        #expect(page(.unavailable).firstStep(isSignedOut: false) == .askAgain)
        #expect(page(.resume).firstStep(isSignedOut: false) == .play)
    }

    /// The server may well be running: asking it again would never help.
    @Test func signedOutTheFirstButtonSignsIn() {
        #expect(page(.unavailable).firstStep(isSignedOut: true) == .signIn)
        #expect(page(.play).firstStep(isSignedOut: true) == .signIn)
    }

    @Test func chaptersKeepTheHeadingsThatBeginOverThem() {
        let chapters = (0..<3).map { ChapterStop(id: "\($0)", number: nil, title: "\($0)", startMs: 0, durationMs: 1) }
        let part = BookPartHeader(title: "Part I", chapterId: "1", chapterCount: 1, durationMs: 1)
        let merged = BookPartHeader(title: "Coda", chapterId: "2", chapterCount: 0, durationMs: 1, mergedIndex: 2)
        let stops = ChapterStop.stops(
            of: chapters,
            outline: [.chapter(index: 0, number: 1), .book(title: "Book One", chapterId: "1"), .part(part),
                      .chapter(index: 1, number: 1), .part(merged)]
        )
        #expect(stops.map(\.book) == [nil, "Book One", nil])
        #expect(stops.map(\.part) == [nil, part, merged])
        #expect(stops.map(\.number) == [1, 1, nil])
        #expect(stops.map(\.title) == ["0", "1", "2"])
    }

    @Test func withoutAnOutlineTheyAreNumberedInOrder() {
        let chapters = (0..<2).map { ChapterStop(id: "\($0)", number: nil, title: "\($0)", startMs: 0, durationMs: 1) }
        #expect(ChapterStop.stops(of: chapters, outline: nil).map(\.number) == [1, 2])
    }
}
