import Testing
@testable import ListenUpTV

@Suite("A book's menu")
struct BookMenuTests {
    private func facts(
        _ action: BookPage.Action = .play, series: String? = nil, authors: [String] = ["a1"]
    ) -> BookMenuFacts {
        BookMenuFacts(
            bookId: "b1", action: action, seriesId: series, authors: authors.map { .init(id: $0, name: $0) }
        )
    }

    @Test func leadsWithPlayingAndEndsWithTheShelf() {
        #expect(
            BookMenuItem.items(facts(.resume, series: "s1"))
                == [.play(.resume), .goToBook, .goToSeries("s1"), .goToAuthor("a1"), .addToShelf]
        )
    }

    @Test func hasNoSeriesOrAuthorWhereThereIsNone() {
        #expect(BookMenuItem.items(facts(authors: [])) == [.play(.play), .goToBook, .addToShelf])
    }

    @Test func asksWhichOfSeveralAuthors() {
        let items = BookMenuItem.items(facts(authors: ["a1", "a2"]))
        #expect(items == [.play(.play), .goToBook, .chooseAuthor, .addToShelf])
    }

    @Test func leavesPlayingOutWhileTheBookCannotPlay() {
        #expect(BookMenuItem.items(facts(.unavailable)).first == .goToBook)
    }

    @Test func offersWhatNeedsNoLookingUpAtOnce() {
        #expect(BookMenuItem.items(nil) == [.goToBook, .addToShelf])
    }
}
