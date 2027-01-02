import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

private typealias Fixture = SeriesOrderFixture

/// The series page's books in each order, as VoiceOver and large text meet them.
@Suite("Series order accessibility", .serialized)
struct SeriesOrderAccessibilityTests {
    private func host(
        _ state: SeriesDetailUiStateReady,
        size: CGSize = CGSize(width: 393, height: 1400),
        dynamicTypeSize: DynamicTypeSize = .large
    ) async -> HostedView {
        let observer = Fixture.observer(state)
        return await HostedView(
            NavigationStack { List { SeriesBooksSections(observer: observer) }.listStyle(.insetGrouped) },
            size: size,
            dynamicTypeSize: dynamicTypeSize
        )
    }

    private func orderButton(in hosted: HostedView) throws -> AccessibilityStop {
        try #require(hosted.stop(labelled: "Reading Order"), "\(hosted.tree)")
    }

    @Test func theOrderButtonSaysWhichOrderShowsAndWhereItComesFrom() async throws {
        let hosted = await host(Fixture.ready(name: "Mistborn", order: Fixture.inherited()))
        defer { hosted.close() }
        let button = try orderButton(in: hosted)
        #expect(button.value == "Ultimate Read Order, From Cosmere")
        #expect(button.isButton)
        #expect(button.frame.height >= TapTarget.minimum - 0.5, "\(button)")
    }

    @Test func aPageWithOneBookHasNoOrderButton() async {
        let hosted = await host(Fixture.ready(books: [Fixture.elantris]))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Reading Order") == nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Books in series")?.isHeader == true, "\(hosted.tree)")
    }

    @Test func aNumberedRowIsOneStopThatReadsItsPlaceAndProgress() async throws {
        let hosted = await host(Fixture.ready(
            order: Fixture.following(),
            resume: Fixture.resume(at: 3),
            entryProgress: [
                "entry-1": EntryProgressUiFinished.shared,
                "entry-3": EntryProgressUiInProgress(percent: 42, fraction: 0.42, remainingMs: 3_600_000)
            ]
        ))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "1, Elantris, Elantris, Finished") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "2, The Final Empire, Mistborn Era 1 · Book 1") != nil, "\(hosted.tree)")
        let row = try #require(
            hosted.stop(labelled: "3, The Hero of Ages, Mistborn Era 1 · Book 3, 42%, Up next"), "\(hosted.tree)"
        )
        #expect(row.isButton)
    }

    /// The book Continue resumes may be in the order twice: only the place it resumes is up next.
    @Test func onlyTheNextPlaceOfABookHeldTwiceIsUpNext() async {
        let rows = [
            Fixture.row(1, Fixture.heroOfAges, sequence: "3", entryId: "first"),
            Fixture.row(2, Fixture.elantris, series: "Elantris"),
            Fixture.row(3, Fixture.heroOfAges, sequence: "3", entryId: "again")
        ]
        let hosted = await host(Fixture.ready(
            order: Fixture.following(Fixture.numbered(rows: rows)), resume: Fixture.resume(at: 3)
        ))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "1, The Hero of Ages, Mistborn Era 1 · Book 3") != nil, "\(hosted.tree)")
        #expect(hosted.stops(labelContaining: "Up next").map(\.label)
            == ["3, The Hero of Ages, Mistborn Era 1 · Book 3, Up next"])
    }

    @Test func theBooksOutsideTheOrderFoldUnderTheirOwnHeading() async {
        let folded = await host(Fixture.ready(order: Fixture.following()))
        defer { folded.close() }
        #expect(folded.stop(labelled: "Not in This Order")?.isHeader == true, "\(folded.tree)")
        #expect(folded.stop(labelled: "Show all 1") != nil, "\(folded.tree)")
        #expect(folded.stop(labelled: "Expand") != nil, "\(folded.tree)")
        #expect(folded.stops(labelContaining: "Warbreaker").isEmpty, "\(folded.tree)")

        let open = await host(Fixture.ready(order: Fixture.following(Fixture.numbered(isCollapsed: false))))
        defer { open.close() }
        #expect(open.stop(labelled: "Collapse") != nil, "\(open.tree)")
        #expect(open.stops(labelContaining: "Warbreaker").count == 1, "\(open.tree)")
    }

    @Test func anOrderFromAboveReadsItsNoteThenItsLinkBeforeTheBooks() async throws {
        let hosted = await host(Fixture.ready(name: "Mistborn", order: Fixture.inherited()))
        defer { hosted.close() }
        let labels = hosted.stops.map(\.label)
        let note = try #require(labels.firstIndex { $0.hasPrefix("From Cosmere") && $0.contains("2 of its 12") })
        let link = try #require(labels.firstIndex(of: "See Full Order on Cosmere"), "\(hosted.tree)")
        let first = try #require(labels.firstIndex { $0.hasPrefix("2, The Final Empire") }, "\(hosted.tree)")
        #expect(note < link && link < first, "\(hosted.tree)")
    }

    /// Beside a short heading by default; on a line of its own, full width, when large text leaves no room.
    @Test func atAX5TheOrderButtonTakesItsOwnLineInsideTheScreen() async throws {
        let state = Fixture.ready(order: Fixture.following())
        let regular = await host(state)
        defer { regular.close() }
        let beside = try orderButton(in: regular)
        let heading = try #require(regular.stop(labelled: "Books"), "\(regular.tree)")
        #expect(beside.frame.minX > heading.frame.maxX, "\(regular.tree)")

        let large = await host(state, dynamicTypeSize: .accessibility5)
        defer { large.close() }
        let below = try orderButton(in: large)
        let largeHeading = try #require(large.stop(labelled: "Books"), "\(large.tree)")
        #expect(below.frame.minY >= largeHeading.frame.maxY - 1, "\(large.tree)")
        #expect(large.stops.allSatisfy { $0.frame.maxX <= 393.5 && $0.frame.minX >= -0.5 }, "\(large.tree)")
    }

    // MARK: - Just looking

    @Test func aLookSaysSoAndOffersFollow() async throws {
        let hosted = await host(Fixture.ready(order: Fixture.looking()))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Just looking. You follow In-world chronology here.") != nil, "\(hosted.tree)")
        let follow = try #require(hosted.stop(labelled: "Follow Ultimate Read Order"), "\(hosted.tree)")
        #expect(follow.isButton)
        #expect(follow.frame.height >= TapTarget.minimum - 0.5, "\(follow)")
    }

    @Test func anOrderYouFollowOffersNoFollow() async {
        let hosted = await host(Fixture.ready(order: Fixture.following()))
        defer { hosted.close() }
        #expect(hosted.stops(labelContaining: "Just looking").isEmpty, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Follow Ultimate Read Order") == nil, "\(hosted.tree)")
    }

    /// Follow picks the order showing.
    @Test func followPicksTheOrderShowing() async {
        var chosen: [SeriesOrderPick] = []
        let hosted = await HostedView(SeriesBooksHeader(
            title: "Books", count: 4, order: SeriesOrderPage(Fixture.ready(order: Fixture.looking())),
            actions: SeriesOrderActions(choose: { chosen.append($0) }, showAll: {})
        ))
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Follow Ultimate Read Order"), "\(hosted.tree)")
        #expect(chosen == [Fixture.ultimatePick])
    }

    @Test func atAX5TheLookFitsTheScreen() async {
        let hosted = await host(Fixture.ready(order: Fixture.looking()), dynamicTypeSize: .accessibility5)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Follow Ultimate Read Order") != nil, "\(hosted.tree)")
        #expect(hosted.stops.allSatisfy { $0.frame.maxX <= 393.5 && $0.frame.minX >= -0.5 }, "\(hosted.tree)")
    }

    // MARK: - The full list

    @Test func theFullListMarksTheOrderShowingAndChoosesAnother() async throws {
        var chosen: [SeriesOrderPick] = []
        let order = SeriesOrderPage(Fixture.ready(order: Fixture.following()))
        let hosted = await HostedView(
            SeriesOrderListSheet(order: order, onChoose: { chosen.append($0) }),
            size: CGSize(width: 393, height: 1000)
        )
        defer { hosted.close() }
        let showing = try #require(hosted.stops(labelContaining: "Ultimate Read Order").first, "\(hosted.tree)")
        #expect(showing.isSelected)
        let other = try #require(hosted.stops(labelContaining: "In-world chronology").first, "\(hosted.tree)")
        #expect(!other.isSelected)
        #expect(other.label == "In-world chronology, By Jess · 18 books")
        #expect(hosted.activate(labelled: other.label))
        #expect(chosen == [.userMade("in-world")])
    }
}
