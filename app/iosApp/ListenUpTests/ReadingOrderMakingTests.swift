import Foundation
import ListenupContract
import Shared
import Testing
@testable import ListenUp

private typealias Fixture = ReadingOrderEditorFixture

/// Making an order from the series page, and the note about new books.
@Suite("Making a reading order")
struct ReadingOrderMakingTests {
    private typealias Page = SeriesOrderFixture

    private func making(_ ready: SeriesDetailUiStateReady) -> SeriesOrderMaking { SeriesOrderMaking(ready) }

    /// New follows the permission to make orders, Edit the order showing, and neither answers for the other.
    @Test(arguments: [false, true], [false, true])
    func newAndEditAreEachOfferedOnlyToAReaderWhoMay(canMake: Bool, canEdit: Bool) {
        let ready = Page.ready(order: Page.following(canEdit: canEdit), canMakeOrders: canMake)
        #expect(making(ready).isOffered == canMake)
        #expect(SeriesOrderPage(ready).editable?.pick == (canEdit ? Page.ultimatePick : nil))
    }

    /// An order made there could never be filled, so New stays where it is and says why.
    @Test func aServerTooOldToFillAnOrderGraysNew() {
        let old = FeatureAvailabilityNeedsNewerServer(
            neededVersion: "0.9.21", serverVersion: "0.9.10", isAdmin: false
        )
        let grayed = making(Page.ready(canMakeOrders: true, makingOrders: old))
        #expect(grayed.isOffered)
        #expect(grayed.availability.reason == "Needs ListenUp server 0.9.21 or newer")
        #expect(making(Page.ready(canMakeOrders: true)).availability == .available)
    }

    /// An order the reader may edit is in the menu, but it isn't the one showing.
    @Test func anEditableOrderThatIsNotShowingIsNotOffered() {
        var page = SeriesOrderPage(Page.ready(order: Page.following(canEdit: true)))
        page.selected = .series
        #expect(page.editable == nil)
    }

    @Test func theOrderShowingIsTheOneToEdit() {
        let page = SeriesOrderPage(Page.ready(order: Page.following(canEdit: true), canMakeOrders: true))
        #expect(page.editable?.name == "Ultimate Read Order")
        #expect(page.editable?.pick == Page.ultimatePick)
    }

    /// On Mistborn's page a bare "New Reading Order…" could be taken for one of Cosmere's.
    @Test func onASubSeriesTheNewOrderNamesItsSeries() {
        let top = SeriesOrderPage(Page.ready(canMakeOrders: true))
        #expect(SeriesOrderText.makeNew(for: top.newOrderSeriesName) == "New Reading Order…")
        let sub = SeriesOrderPage(Page.ready(name: "Mistborn", canMakeOrders: true, ancestors: [Page.cosmere]))
        #expect(SeriesOrderText.makeNew(for: sub.newOrderSeriesName) == "New Reading Order for Mistborn…")
    }

    @Test func aRefusedNameStaysInTheSheet() {
        let refused = NewOrderUi(nameError: Fixture.nameTaken, isCreating: false)
        let form = making(Page.ready(canMakeOrders: true, newOrder: refused)).form
        #expect(form == NewOrderForm(
            nameError: "This series already has a reading order with that name.", isCreating: false
        ))
    }

    @Test func theMakerHearsAboutNewBooks() {
        let nudge = NewBooksNudgeUi(orderId: "ultimate", seriesName: "Cosmere", count: 2)
        #expect(making(Page.ready(nudge: nudge)).newBooks
            == NewBooksNote(
                orderId: "ultimate", text: "2 new books in Cosmere aren't in this order", action: "Add Them"
            ))
    }

    /// The editor is another sheet: it opens once the name sheet has left, whichever of the two is told first.
    @Test func theEditorOpensOnceTheNameSheetHasGone() {
        let open = Page.ready(canMakeOrders: true, newOrder: NewOrderUi(nameError: nil, isCreating: true))
        let closed = Page.ready(canMakeOrders: true)

        let madeFirst = Page.observer(open)
        madeFirst.handle(OrderMade(orderId: "new", seriesId: "page"))
        #expect(madeFirst.orderToEdit == nil)
        madeFirst.apply(closed)
        #expect(madeFirst.orderToEdit == nil)
        madeFirst.newOrderSheetClosed()
        #expect(madeFirst.orderToEdit == "new")
        madeFirst.editorOpened()
        #expect(madeFirst.orderToEdit == nil)

        let goneFirst = Page.observer(open)
        goneFirst.apply(closed)
        goneFirst.newOrderSheetClosed()
        #expect(goneFirst.orderToEdit == nil)
        goneFirst.handle(OrderMade(orderId: "new", seriesId: "page"))
        #expect(goneFirst.orderToEdit == "new")
    }

    /// Said while the name sheet is still closing, VoiceOver's move back to the page would talk over it.
    @Test func theNewOrderIsAnnouncedOnceTheNameSheetHasGone() {
        var spoken: [String] = []
        let observer = Page.observer(
            Page.ready(canMakeOrders: true, newOrder: NewOrderUi(nameError: nil, isCreating: true)),
            announce: { spoken.append($0) }
        )
        let made = SeriesOrderChoiceUiUserMade(orderId: "ultimate")
        observer.handle(Page.followed(made, orderName: "Ultimate Read Order"))
        #expect(spoken.isEmpty)
        observer.apply(Page.ready(canMakeOrders: true))
        observer.newOrderSheetClosed()
        #expect(spoken == ["Following Ultimate Read Order"])
        observer.newOrderSheetClosed()
        #expect(spoken.count == 1)
    }

    @Test func theObserverListensForOrdersMade() async throws {
        let observer = SeriesDetailObserver(
            viewModel: Dependencies.shared.createSeriesDetailViewModel(),
            events: ListedEvents(events: [any SeriesDetailEvent]()),
            ordersMade: ListedEvents(events: [OrderMade(orderId: "new", seriesId: "page")]),
            playerObserver: .detached(PlayerUiStateNothingLoaded.shared),
            announce: { _ in }
        )
        for _ in 0..<200 where observer.orderToEdit == nil { try await Task.sleep(for: .milliseconds(10)) }
        #expect(observer.orderToEdit == "new")
    }
}
