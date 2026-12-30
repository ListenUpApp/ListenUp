import ListenupContract
@preconcurrency import Shared
import Testing
@testable import ListenUpTV

@Suite("SearchPage")
struct SearchPageTests {
    private let found = SearchFindings(series: [.init(id: "s1", name: "Sherlock Holmes", bookCount: 9)])

    @Test func whatWasFoundStaysUntilTheNextAnswer() {
        #expect(SearchPage.found(found).whileSearching() == .found(found))
        #expect(SearchPage.nothing(query: "holmse").whileSearching() == .nothing(query: "holmse"))
        #expect(SearchPage.tooShort.whileSearching() == .searching)
        #expect(SearchPage.failed.whileSearching() == .searching)
    }

    @Test func nothingFoundNamesWhatWasAsked() {
        #expect(SearchPage(SearchFindings(), query: "holmse") == .nothing(query: "holmse"))
        #expect(SearchPage(found, query: "holm") == .found(found))
    }

    @Test func aSeriesSaysHowManyBooksWhereThatIsKnown() {
        #expect(found.series[0].line == "Sherlock Holmes · 9 Books")
        #expect(SearchFindings.Series(id: "s2", name: "Cosmere", bookCount: nil).line == "Cosmere")
    }

    @Test func everythingFoundIsShown() {
        let books = (1...30).map { hit("b\($0)", .book) }
        let series = (1...15).map { hit("s\($0)", .series) }
        let people = (1...15).map { hit("p\($0)", .contributor) }
        let found = SearchFindings(books + series + people)
        #expect(found.books.count == 30)
        #expect(found.series.count == 15)
        #expect(found.people.count == 15)
    }

    private func hit(_ id: String, _ type: SearchHitType) -> SearchHit {
        SearchHit(
            id: id, type: type, name: "Name", subtitle: nil, author: nil, narrator: nil, seriesName: nil, duration: nil,
            bookCount: nil, genreSlugs: nil, tags: nil, coverPath: nil, coverHash: nil, score: 0, highlight: nil,
            isHeld: false, seriesPath: [], imagePath: nil, imageFrame: nil
        )
    }
}
