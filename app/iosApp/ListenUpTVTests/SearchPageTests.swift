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
}
