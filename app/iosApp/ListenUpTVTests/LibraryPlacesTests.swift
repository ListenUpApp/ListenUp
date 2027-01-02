import Testing
@testable import ListenUpTV

@Suite("LibraryPlaces")
struct LibraryPlacesTests {
    @Test func aPageOpensOnTopOfWhereTheyAre() {
        let places = LibraryPlaces()
        places.place = .search
        places.open(.series("s1"))
        places.open(.book("b1"))
        #expect(places.place == .search)
        #expect(places.paths[.search] == [.series("s1"), .book("b1")])
    }

    /// Their own page has nothing on top of it, so a book opened from the player goes to Home.
    @Test func aPlaceWithoutPagesLeadsThereByWayOfHome() {
        let places = LibraryPlaces()
        places.place = .person
        places.open(.book("b1"))
        #expect(places.place == .home)
        #expect(places.paths[.home] == [.book("b1")])
    }

    /// Go to Book from the player, over the page of that same book.
    @Test func thePageThatIsOpenIsNotOpenedAgain() {
        let places = LibraryPlaces()
        places.open(.book("b1"))
        places.open(.book("b1"))
        #expect(places.paths[.home] == [.book("b1")])
    }

    @Test func onlyTheLastPageOfThePlaceTheyAreInIsInFront() {
        let places = LibraryPlaces()
        #expect(places.isInFront(nil, at: .home))
        #expect(!places.isInFront(nil, at: .person))
        places.open(.book("b1"))
        #expect(places.isInFront(.book("b1"), at: .home))
        #expect(!places.isInFront(nil, at: .home))
        places.place = .person
        #expect(places.isInFront(nil, at: .person))
        #expect(!places.isInFront(.book("b1"), at: .home))
    }

    @Test func goingToTheBooksLeavesNoPageOpenAnywhere() {
        let places = LibraryPlaces()
        places.open(.book("b1"))
        places.openBooks()
        #expect(places.place == .books)
        #expect(places.paths.isEmpty)
    }
}
