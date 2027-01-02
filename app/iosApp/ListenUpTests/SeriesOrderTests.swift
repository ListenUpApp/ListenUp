import Shared
import Testing
@testable import ListenUp

private typealias Fixture = SeriesOrderFixture

/// How the shared reading orders become the page's native ones: each list kind, the groups and the selection.
@Suite("Series order projections")
struct SeriesOrderPageTests {
    private func page(
        _ order: SeriesOrderUi, name: String = "Cosmere", books: [BookListItem] = Fixture.books
    ) -> SeriesOrderPage {
        SeriesOrderPage(Fixture.ready(name: name, books: books, order: order))
    }

    private func numbered(_ page: SeriesOrderPage) throws -> NumberedOrder { try #require(page.numbered) }

    @Test func seriesOrderKeepsThePagesOwnSections() {
        let page = page(.builtIn())
        #expect(page.listing == .sections)
        #expect(page.selected == .series)
        #expect(page.selectedName == "Series Order")
        #expect(page.allGroups.map(\.title) == ["Built-In"])
        #expect(page.ownOrderLine == nil)
        #expect(page.fullOrderNote == nil)
        #expect(page.followingOn == nil)
    }

    @Test func publicationOrderDatesEachBookAndSaysWhenItCannot() {
        let page = page(Fixture.publication())
        guard case .byPublication(let books) = page.listing else {
            Issue.record("\(page.listing)")
            return
        }
        #expect(page.selectedName == "Publication Order")
        #expect(books.map(\.book.id) == ["el", "wb"])
        #expect(books.map { SeriesOrderText.year($0.year) } == ["2005", "No date"])
    }

    @Test func aUserMadeOrderNumbersItsBooksAndSaysWhereEachSits() throws {
        let page = page(Fixture.following(Fixture.numbered(rows: Fixture.ultimateRows + [
            Fixture.row(4, Fixture.warbreaker, series: "Cosmere", isAlsoIn: true)
        ])))
        let order = try numbered(page)
        #expect(page.selected == Fixture.ultimatePick)
        #expect(page.selectedName == "Ultimate Read Order")
        #expect(order.books.map(\.number) == [1, 2, 3, 4])
        #expect(
            order.books.map(\.place)
                == ["Elantris", "Mistborn Era 1 · Book 1", "Mistborn Era 1 · Book 3", "Also in Cosmere"]
        )
        #expect(order.notInOrder.map(\.id) == ["wb"])
        #expect(order.isNotInOrderCollapsed)
    }

    /// An order may hold a book twice, so each row is its place, never its book.
    @Test func aBookHeldTwiceIsTwoRows() throws {
        let order = try numbered(page(Fixture.following(Fixture.numbered(rows: [
            Fixture.row(1, Fixture.elantris, entryId: "first"),
            Fixture.row(2, Fixture.finalEmpire),
            Fixture.row(3, Fixture.elantris, entryId: "again")
        ]))))
        #expect(order.books.map(\.book.id) == ["el", "fe", "el"])
        #expect(Set(order.books.map(\.id)) == ["first", "entry-2", "again"])
    }

    @Test func aPageWithOneBookOffersNoOrdersUntilSomeoneMakesOne() {
        #expect(!page(.builtIn(), books: [Fixture.elantris]).isOffered)
        #expect(page(Fixture.following(), books: [Fixture.elantris]).isOffered)
        #expect(page(.builtIn()).isOffered)
    }

    // MARK: - Where the order comes from

    @Test func anOrderMadeHereSaysWhoMadeItAndHowMuchItCovers() {
        #expect(page(Fixture.following()).ownOrderLine == "By Simon · 3 of 4 books")
        #expect(page(Fixture.following()).fullOrderNote == nil)
        let whole = Fixture.numbered(notInOrder: [])
        #expect(page(Fixture.following(whole)).ownOrderLine == "By Simon · 4 books")
    }

    /// A book the order has only some parts of is listed below as well, and is one of the order's books.
    @Test func aBookInPartsIsOneOfTheOrdersBooks() {
        let parts = Fixture.numbered(
            rows: [Fixture.row(1, Fixture.warbreaker), Fixture.row(2, Fixture.warbreaker)], total: 1,
            notInOrder: Fixture.books
        )
        #expect(page(Fixture.following(parts)).ownOrderLine == "By Simon · 1 of 4 books")
    }

    @Test func anOrderOfOnlyABookFromOutsideTheSeriesSaysItHasOne() {
        let outside = Fixture.numbered(
            rows: [Fixture.row(1, libraryBook("nt", title: "Night Tales"))], total: 1, notInOrder: Fixture.books
        )
        #expect(page(Fixture.following(outside)).ownOrderLine == "By Simon · 1 book")
    }

    /// The narrow line under a title wraps after a dot, never before one or inside "Book 2".
    @Test func aRowsDetailWrapsOnlyAfterADot() {
        #expect(
            SeriesOrderText.rowDetail("Mistborn Era 1 · Book 2", status: "Finished")
                == "Mistborn Era 1\u{00A0}· Book\u{00A0}2\u{00A0}· Finished"
        )
        #expect(SeriesOrderText.rowDetail("Also in Cosmere", status: nil) == "Also in Cosmere")
    }

    @Test func anOrderWithNoBooksYetSaysSo() {
        let empty = Fixture.numbered(rows: [], total: 0, notInOrder: Fixture.books, isCollapsed: false)
        #expect(page(Fixture.following(empty)).ownOrderLine == "By Simon · No books in this order yet")
    }

    @Test func anOrderFromAboveSaysHowMuchIsHereAndLinksToTheWhole() throws {
        let page = page(Fixture.inherited(), name: "Mistborn")
        let note = try #require(page.fullOrderNote)
        #expect(note.source == "From Cosmere")
        #expect(note.share == "2 of its 12 books are in Mistborn. Numbers are their places in the full order.")
        #expect(note.link == "See Full Order on Cosmere")
        #expect(note.seriesId == "cosmere")
        #expect(page.ownOrderLine == nil)
    }

    @Test func theShareReadsRightForOneBookAllOfThemAndNone() {
        #expect(
            SeriesOrderText.share(here: 1, total: 12, pageName: "Elantris")
                == "1 of its 12 books is in Elantris. The number is its place in the full order."
        )
        #expect(SeriesOrderText.share(here: 3, total: 3, pageName: "Mistborn") == "All of its books are in Mistborn.")
        #expect(SeriesOrderText.share(here: 0, total: 0, pageName: "Mistborn") == "No books in this order yet")
    }

    @Test func aBookTheOrderHoldsTwiceIsOneOfTheBooksHere() {
        let page = page(Fixture.inherited(rows: [
            Fixture.row(2, Fixture.finalEmpire, sequence: "1"),
            Fixture.row(4, Fixture.heroOfAges, sequence: "3"),
            Fixture.row(7, Fixture.finalEmpire, sequence: "1", entryId: "again")
        ]), name: "Mistborn")
        #expect(page.fullOrderNote?.share.hasPrefix("2 of its 12 books are in Mistborn.") == true)
    }

    /// Once the next book is begun its row only shows how far; VoiceOver is told that it is next as well.
    @Test func voiceOverHearsThatABegunBookIsNext() {
        #expect(SeriesOrderText.spokenStatus(percent: 42, isFinished: false, isNext: true) == "42%, Up next")
        #expect(SeriesOrderText.spokenStatus(percent: 42, isFinished: false, isNext: false) == "42%")
        #expect(SeriesOrderText.spokenStatus(percent: nil, isFinished: false, isNext: true) == "Up next")
        #expect(SeriesOrderText.spokenStatus(percent: nil, isFinished: true, isNext: true) == "Finished")
        #expect(SeriesOrderText.spokenStatus(percent: nil, isFinished: false, isNext: false) == nil)
    }

    @Test func anEmptyOrderFromAboveNeverClaimsAllItsBooksAreHere() {
        let page = page(Fixture.inherited(rows: [], total: 0, notInOrder: Fixture.books), name: "Mistborn")
        #expect(page.fullOrderNote?.share == "No books in this order yet")
    }

    /// Whose choice the page follows and whose order it is can differ; the same series is never named for both.
    @Test func whoseChoiceIsSaidOnlyWhenTheOrderDoesNotNameThatSeries() {
        #expect(page(Fixture.inherited(), name: "Era 1").followingOn == nil)
        let fromBetween = page(Fixture.inherited(from: Fixture.mistborn), name: "Era 1")
        #expect(fromBetween.followingOn == "Following on Mistborn")
        #expect(fromBetween.fullOrderNote?.source == "From Cosmere")
        #expect(page(.builtIn(inheritedFrom: Fixture.cosmere)).followingOn == "Following on Cosmere")
    }

    @Test func theButtonTellsVoiceOverTheOrderAndItsSource() {
        #expect(page(Fixture.following()).accessibilityValue == "Ultimate Read Order")
        #expect(page(Fixture.inherited()).accessibilityValue == "Ultimate Read Order, From Cosmere")
    }
}

/// A page opened on an order the reader doesn't follow there.
@Suite("Series order just looking")
struct SeriesOrderJustLookingTests {
    private func page(_ order: SeriesOrderUi) -> SeriesOrderPage { SeriesOrderPage(Fixture.ready(order: order)) }

    @Test func theNoteNamesTheOrderYouFollow() {
        #expect(page(Fixture.looking()).justLooking?.note == "Just looking. You follow In-world chronology here.")
        let builtIn = page(Fixture.looking(following: SeriesOrderChoiceUiPublication.shared, name: nil))
        #expect(builtIn.justLooking?.note == "Just looking. You follow Publication Order here.")
    }

    @Test func whereNobodyChoseTheNoteNamesNothingAndTheMenuTicksSeriesOrder() {
        let page = page(Fixture.looking(following: nil, name: nil))
        #expect(page.justLooking?.note == "Just looking.")
        #expect(page.followed == .series)
    }

    @Test func theButtonSaysYouAreJustLooking() {
        #expect(page(Fixture.looking()).accessibilityValue == "Ultimate Read Order, Just looking.")
    }

    @Test func anOrderYouFollowIsTheOneShowing() {
        let page = page(Fixture.following())
        #expect(page.justLooking == nil)
        #expect(page.followed == Fixture.ultimatePick)
    }
}

/// What the pop-up button and the full list offer.
@Suite("Series order menu")
struct SeriesOrderMenuTests {
    private func page(orders count: Int, selected: String, look: JustLookingUi? = nil) -> SeriesOrderPage {
        let own = (1...count).map { Fixture.option("o\($0)", "Order \($0)", isSelected: "o\($0)" == selected) }
        let order = SeriesOrderUi(
            selected: SeriesOrderChoiceUiUserMade(orderId: selected),
            inheritedFrom: nil,
            groups: [
                Fixture.group(Fixture.mistborn, isOwn: true, own),
                Fixture.group(Fixture.cosmere, isOwn: false, [Fixture.option("up", "From Above", booksHere: 6)])
            ],
            list: Fixture.numbered(),
            justLooking: look
        )
        return SeriesOrderPage(Fixture.ready(name: "Mistborn", order: order))
    }

    private func picks(_ groups: [SeriesOrderGroup]) -> [SeriesOrderPick] { groups.flatMap(\.options).map(\.pick) }

    @Test func ordersAreGroupedByTheSeriesTheyWereMadeFor() {
        let page = page(orders: 2, selected: "o1")
        #expect(page.menuGroups.map(\.title) == ["Built-In", "Mistborn", "From Cosmere"])
        #expect(page.menuGroups.map { $0.options.map(\.name) } == [
            ["Series Order", "Publication Order"], ["Order 1", "Order 2"], ["From Above"]
        ])
        #expect(page.menuGroups[1].options[0].detail == "By Simon · 12 books")
        #expect(page.menuGroups[2].options[0].detail == "6 of 12 books here")
        #expect(!page.hasMoreThanMenu)
    }

    @Test func exactlyFiveOrdersNeedNoFullList() {
        #expect(!page(orders: 4, selected: "o1").hasMoreThanMenu)
        #expect(page(orders: 5, selected: "o1").hasMoreThanMenu)
    }

    @Test func aLongMenuListsFiveAndTheRestAreInTheFullList() {
        let page = page(orders: 8, selected: "o2")
        #expect(picks(page.menuGroups) == [.series, .publication] + (1...5).map { .userMade("o\($0)") })
        #expect(picks(page.allGroups).count == 11)
    }

    @Test func theOrderShowingIsAlwaysInTheMenu() {
        let page = page(orders: 8, selected: "o8")
        #expect(picks(page.menuGroups) == [.series, .publication] + [1, 2, 3, 4, 8].map { .userMade("o\($0)") })
    }

    @Test func theOrderShowingAndTheOneYouFollowAreBothInTheMenu() {
        let look = JustLookingUi(
            followed: SeriesOrderChoiceUiUserMade(orderId: "o8"), followedName: "Order 8", followedInheritedFrom: nil
        )
        let page = page(orders: 8, selected: "o7", look: look)
        #expect(picks(page.menuGroups) == [.series, .publication] + [1, 2, 3, 7, 8].map { .userMade("o\($0)") })
    }

    @Test func theOrderYouFollowIsInTheMenuWhileYouLookAtAnother() {
        let look = JustLookingUi(
            followed: SeriesOrderChoiceUiUserMade(orderId: "o8"), followedName: "Order 8", followedInheritedFrom: nil
        )
        let page = page(orders: 8, selected: "o2", look: look)
        #expect(page.followed == .userMade("o8"))
        #expect(picks(page.menuGroups).contains(.userMade("o8")))
    }

    @Test func searchFindsAnOrderByNameAndDropsEmptyGroups() {
        let groups = page(orders: 8, selected: "o1").allGroups
        #expect(groups.matching("above").map(\.title) == ["From Cosmere"])
        #expect(groups.matching("  ") == groups)
        #expect(groups.matching("nothing").isEmpty)
    }

    @Test(arguments: [SeriesOrderPick.series, .publication, .userMade("x")])
    func aPickCrossesToTheSharedChoiceAndBack(_ pick: SeriesOrderPick) {
        #expect(SeriesOrderPick(pick.kotlinChoice) == pick)
    }
}

/// iOS confirms a pick in the page itself, so what is left to say is said to VoiceOver — once the pick has taken.
@Suite("Series order announcement")
struct SeriesOrderAnnouncementTests {
    /// Through the flow the observer listens to, so an observer that stopped listening fails here.
    @Test func aPickThatTookEffectIsAnnouncedByItsOrdersName() async throws {
        var spoken: [String] = []
        let events = ListedEvents<any SeriesDetailEvent>(events: [
            Fixture.followed(SeriesOrderChoiceUiUserMade(orderId: "ultimate"), orderName: Fixture.ultimate),
            Fixture.followed(SeriesOrderChoiceUiPublication.shared, orderName: nil)
        ])
        let observer = SeriesDetailObserver(
            viewModel: Dependencies.shared.createSeriesDetailViewModel(),
            events: events,
            ordersMade: ListedEvents(events: [OrderMade]()),
            playerObserver: .detached(PlayerUiStateNothingLoaded.shared),
            announce: { spoken.append($0) }
        )
        for _ in 0..<200 where spoken.count < 2 {
            try await Task.sleep(for: .milliseconds(10))
        }
        withExtendedLifetime(observer) {
            #expect(spoken == ["Following Ultimate Read Order", "Following Publication Order"])
        }
    }

    /// Picking says nothing by itself: a pick that could not be saved sends no event, so it must stay silent.
    @Test func aPickIsSilentUntilItTakesEffect() {
        var spoken: [String] = []
        let observer = Fixture.observer(Fixture.ready(order: Fixture.following()), announce: { spoken.append($0) })
        observer.chooseOrder(.publication)
        #expect(spoken.isEmpty)
    }
}

/// Plays back `events` in order. An `AsyncStream` needs its elements to be `Sendable`, and Kotlin's events are not.
struct ListedEvents<Element>: AsyncSequence {
    let events: [Element]

    func makeAsyncIterator() -> Iterator { Iterator(rest: events.makeIterator()) }

    struct Iterator: AsyncIteratorProtocol {
        var rest: IndexingIterator<[Element]>

        mutating func next() async -> Element? { rest.next() }
    }
}

/// Continue under a user-made order: the button names the book on every page, and the line says its place.
@Suite("Series order Continue")
struct SeriesOrderContinueTests {
    @Test func aFlatPageInAnOrderNamesTheBookAndItsPlace() {
        let observer = Fixture.observer(Fixture.ready(order: Fixture.following(), resume: Fixture.resume(at: 4)))
        #expect(!observer.isGrouped)
        #expect(observer.continueButtonTitle == "Continue The Hero of Ages")
        #expect(observer.continueSubtitle == "Ultimate Read Order · 4 of 12")
    }

    /// The order is finished, so Continue has moved on to a book outside it: no series number beside the order's own.
    @Test func aFlatPagePastItsOrderStillNamesTheBook() {
        let observer = Fixture.observer(Fixture.ready(order: Fixture.following(), resume: Fixture.resume(at: nil)))
        #expect(!observer.isGrouped)
        #expect(observer.continueButtonTitle == "Continue The Hero of Ages")
        #expect(observer.continueSubtitle == "Mistborn Era 1 · Book 3")
    }

    @Test func aFlatPageOutsideAnOrderHasNoLineUnderneath() {
        let observer = Fixture.observer(Fixture.ready(resume: Fixture.resume(at: nil)))
        #expect(observer.continueSubtitle == nil)
        #expect(observer.continueButtonTitle == "Continue")
    }

    @Test func aGroupedPageSaysTheOrderInsteadOfTheSeries() {
        let child = ChildSeriesUi(
            id: "m", name: "Mistborn", coverPath: nil, bookCount: 2, finishedCount: 0, subSeriesCount: 0
        )
        let inOrder = Fixture.observer(
            Fixture.ready(order: Fixture.following(), childSeries: [child], resume: Fixture.resume(at: 4))
        )
        #expect(inOrder.continueSubtitle == "Ultimate Read Order · 4 of 12")
        let outside = Fixture.observer(Fixture.ready(childSeries: [child], resume: Fixture.resume(at: nil)))
        #expect(outside.continueSubtitle == "Mistborn Era 1 · Book 3")
    }
}
