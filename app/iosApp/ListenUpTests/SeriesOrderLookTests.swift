import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

private typealias Fixture = SeriesOrderFixture

/// A look at an order lasts as long as its page is looking: through a rebuild, not past the reader's own choice.
@Suite("Series order look", .serialized)
struct SeriesOrderLookTests {
    @Test func thePageOpensOnTheOrderItsDestinationNames() async {
        let tabs = await Tabs(opening: SeriesDestination(id: "cosmere", orderId: "in-world"))
        defer { tabs.close() }
        #expect(tabs.openings == [["look cosmere in-world"]])
    }

    @Test func aDestinationWithNoOrderOpensThePageAsFollowed() async {
        let tabs = await Tabs(opening: SeriesDestination(id: "cosmere"))
        defer { tabs.close() }
        #expect(tabs.openings == [["load cosmere"]])
    }

    /// Following the order, or picking another, ends the look for good.
    @Test func aPageRebuiltAfterItsLookEndedShowsWhatTheReaderFollows() async {
        let tabs = await Tabs(opening: SeriesDestination(id: "cosmere", orderId: "in-world"))
        defer { tabs.close() }
        tabs.show(Fixture.looking())
        tabs.show(Fixture.following())
        await tabs.settle()
        #expect(tabs.openings.count == 1, "ending a look must not rebuild the page")
        #expect(tabs.shell.path(for: .home).count == 1)

        await tabs.rebuild()
        #expect(tabs.openings.last == ["load cosmere"])
    }

    /// The order was followed on another device while the app was closed, so this page never says "Just looking".
    /// Picking another order still ends the look.
    @Test func aPickEndsALookThatNeverShowed() async {
        let tabs = await Tabs(opening: SeriesDestination(id: "cosmere", orderId: "in-world"))
        defer { tabs.close() }
        tabs.show(Fixture.following())
        tabs.pages.last?.observer.handle(Fixture.followed(SeriesOrderChoiceUiPublication.shared, orderName: nil))
        await tabs.rebuild()
        #expect(tabs.openings.count > 1)
        #expect(tabs.openings.last == ["load cosmere"])
    }

    /// Out of sight for a while, the page goes through Loading and comes back still looking.
    @Test func aPageRebuiltDuringItsLookKeepsLooking() async {
        let tabs = await Tabs(opening: SeriesDestination(id: "cosmere", orderId: "in-world"))
        defer { tabs.close() }
        tabs.show(Fixture.looking())
        tabs.pages.last?.observer.apply(SeriesDetailUiStateLoading.shared)
        tabs.show(Fixture.looking())
        await tabs.rebuild()
        #expect(tabs.openings.count > 1)
        #expect(tabs.openings.last == ["look cosmere in-world"])
    }

    /// The order can still be on its way when the page is first ready.
    @Test func aLookThatHasNotShownYetIsKept() async {
        let tabs = await Tabs(opening: SeriesDestination(id: "cosmere", orderId: "in-world"))
        defer { tabs.close() }
        tabs.show(.builtIn())
        await tabs.rebuild()
        #expect(tabs.openings.count > 1)
        #expect(tabs.openings.last == ["look cosmere in-world"])
    }

    /// Through scene storage and back: a look still going returns, and one that ended after that return does not.
    @Test func aRelaunchKeepsALookUntilItEnds() async throws {
        let first = MainShellModel()
        first.open(SeriesDestination(id: "cosmere", orderId: "in-world"))
        let looking = try #require(first.sceneState())
        let second = await Tabs(restoring: looking)
        defer { second.close() }
        #expect(second.openings == [["look cosmere in-world"]])

        second.show(Fixture.looking())
        second.show(Fixture.following())
        let ended = try #require(second.shell.sceneState())
        let third = await Tabs(restoring: ended)
        defer { third.close() }
        #expect(third.openings == [["load cosmere"]])
    }

    /// Every page in the shell gets its actions from here.
    @Test func theShellSuppliesOpenSeries() async {
        struct Probe: View {
            @Environment(\.openSeries) private var openSeries

            var body: some View {
                Button("Open") { openSeries(SeriesDestination(id: "cosmere", orderId: "in-world")) }
            }
        }
        let shell = MainShellModel()
        let hosted = await HostedView(Probe().modifier(ShellNavigationActions(shell: shell)))
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Open"))
        #expect(shell.path(for: .home).count == 1)
    }
}

/// A tab holding a series page over ViewModels with nothing open, whose identity can flip as the shell's does between
/// the sidebar and the tab bar.
private final class Tabs {
    /// Notes how a page asked for its series.
    final class Opener: SeriesPageOpening {
        var calls: [String] = []
        func loadSeries(seriesId: String) { calls.append("load \(seriesId)") }
        func lookAtOrder(seriesId: String, orderId: String) { calls.append("look \(seriesId) \(orderId)") }
    }

    /// Every page built so far, in order.
    final class Pages {
        var built: [(opener: Opener, observer: SeriesDetailObserver)] = []

        func make() -> SeriesDetailObserver {
            let opener = Opener()
            let observer = SeriesDetailObserver(
                viewModel: Dependencies.shared.createSeriesDetailViewModel(),
                events: ListedEvents(events: [any SeriesDetailEvent]()),
                ordersMade: ListedEvents(events: [OrderMade]()),
                opener: opener,
                playerObserver: .detached(PlayerUiStateNothingLoaded.shared),
                announce: { _ in }
            )
            built.append((opener, observer))
            return observer
        }
    }

    @Observable
    final class Flip {
        var usesSidebar = false
    }

    struct Content: View {
        let shell: MainShellModel
        let flip: Flip
        let pages: Pages

        var body: some View {
            NavigationStack(
                path: Binding(get: { shell.path(for: .home) }, set: { shell.setPath($0, for: .home) })
            ) {
                Color.clear.navigationDestination(for: SeriesDestination.self) { destination in
                    SeriesDetailView(destination: destination, makeObserver: { _ in pages.make() })
                }
            }
            .modifier(ShellNavigationActions(shell: shell))
            .id(flip.usesSidebar)
        }
    }

    let shell: MainShellModel
    private let flip = Flip()
    private let made = Pages()
    private let hosted: HostedView

    var pages: [(opener: Opener, observer: SeriesDetailObserver)] { made.built }
    var openings: [[String]] { pages.map(\.opener.calls) }

    convenience init(opening destination: SeriesDestination) async {
        let shell = MainShellModel()
        shell.open(destination)
        await self.init(shell: shell)
    }

    convenience init(restoring saved: Data) async {
        let shell = MainShellModel()
        shell.restore(from: saved)
        await self.init(shell: shell)
    }

    private init(shell: MainShellModel) async {
        self.shell = shell
        hosted = await HostedView(Content(shell: shell, flip: flip, pages: made))
        await settle()
    }

    /// The page on screen hears that its series is in `order`.
    func show(_ order: SeriesOrderUi) { pages.last?.observer.apply(Fixture.ready(order: order)) }

    func rebuild() async {
        flip.usesSidebar.toggle()
        await settle()
    }

    func settle() async { for _ in 0..<4 { await hosted.settle() } }

    func close() { hosted.close() }
}
