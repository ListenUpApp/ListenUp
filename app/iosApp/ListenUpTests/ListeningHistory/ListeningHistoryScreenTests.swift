import Shared
import SwiftUI
import Testing
@testable import ListenUp

/// The history as VoiceOver finds it, in each state, beside and over the list, and at the largest text.
@Suite("Listening history screen", .serialized)
struct ListeningHistoryScreenTests {
    private let commands = RecordedHistoryCommands()

    private func host(
        _ observer: ListeningHistoryObserver,
        size: CGSize = CGSize(width: 393, height: 852),
        dynamicTypeSize: DynamicTypeSize = .large,
        appearance: UIUserInterfaceStyle = .light
    ) async -> HostedView {
        await HostedView(
            NavigationStack { ListeningHistoryScreen(observer: observer) },
            size: size,
            dynamicTypeSize: dynamicTypeSize,
            appearance: appearance
        )
    }

    // MARK: - States

    @Test func loadingSaysSo() async {
        let hosted = await host(commands.observer())
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Loading your listening history") != nil, "\(hosted.tree)")
    }

    @Test func emptyIsOneCalmLine() async {
        let observer = commands.observer()
        observer.apply(ListeningHistoryUiStateEmpty.shared)
        let hosted = await host(observer)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Your listening shows up here, day by day.") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Try again") == nil, "\(hosted.tree)")
    }

    @Test func anErrorOffersAnotherTry() async {
        let observer = commands.observer()
        observer.apply(ListeningHistoryUiStateError.shared)
        let hosted = await host(observer)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Couldn't load your listening history.") != nil, "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Try again"), "\(hosted.tree)")
        #expect(commands.retryCount == 1)
    }

    // MARK: - The list

    @Test func aRowOpensItsSittingAndARemovedBookOpensNothing() async throws {
        let observer = commands.observer()
        observer.apply(HistoryFixture.ready())
        let hosted = await host(observer)
        defer { hosted.close() }
        let heading = try #require(hosted.stop(labelled: "Today, 47 minutes"), "\(hosted.tree)")
        #expect(heading.isHeader)
        #expect(hosted.stop(labelled: "November 2026")?.isHeader == true, "\(hosted.tree)")
        let row = try #require(hosted.stops(labelContaining: "The Long Orbit").first, "\(hosted.tree)")
        #expect(row.isButton)
        #expect(row.value == "1.5×, on iPad")
        #expect(hosted.activate(labelled: row.label))
        #expect(commands.opened == ["s1"])
        let gone = try #require(
            hosted.stops(labelContaining: "A book no longer in your library").first, "\(hosted.tree)"
        )
        #expect(!gone.isButton)
    }

    @Test func briefPlaysUnfold() async throws {
        let observer = commands.observer()
        observer.apply(HistoryFixture.ready())
        let hosted = await host(observer)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "1 brief play")?.value == "Collapsed", "\(hosted.tree)")
        #expect(hosted.stops(labelContaining: "Winter Signal").isEmpty)
        #expect(hosted.activate(labelled: "1 brief play"))
        await hosted.settle()
        #expect(hosted.stop(labelled: "1 brief play")?.value == "Expanded", "\(hosted.tree)")
        #expect(hosted.stops(labelContaining: "Winter Signal").first?.isButton == true, "\(hosted.tree)")
    }

    @Test func everyButtonIsBigEnoughToPress() async {
        let observer = commands.observer()
        observer.apply(HistoryFixture.ready())
        let hosted = await host(observer)
        defer { hosted.close() }
        let buttons = hosted.stops.filter(\.isButton)
        #expect(buttons.count == 2, "\(hosted.tree)")
        for button in buttons {
            #expect(button.frame.height >= TapTarget.minimum, "\(button)")
        }
    }

    /// One book's list doesn't repeat the book: its rows start with their time.
    @Test func oneBooksHistorySaysTheBookOnce() async {
        let observer = commands.observer(bookId: "orbit")
        let today = HistoryFixture.day(HistoryFixture.today, sittings: [HistoryFixture.sitting()])
        observer.apply(HistoryFixture.ready(days: [today]))
        let hosted = await host(observer)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "The Long Orbit · 14 sittings · 7h 55m") != nil, "\(hosted.tree)")
    }

    /// Three years of days: the list opens at the one asked for and reads only the days around it.
    @Test func aLongHistoryOpensAtItsDayWithoutReadingTheRest() async throws {
        let first = HistoryFixture.ms(day: 22, 12, 0)
        let clock = HistoryFixture.clock()
        let dates = (0..<1_000).map { clock.date(ofMs: first - Int64($0) * 86_400_000) }
        var reads: Set<Int> = []
        let content = HistoryContent(
            clock: clock,
            totals: ListenedTotals(sittings: 1_000, listenedMs: 1),
            dates: dates,
            openDay: dates[600],
            days: ListenedDays { index in
                reads.insert(index)
                return ListenedDay(
                    from: HistoryFixture.day(dates[index], sittings: [HistoryFixture.sitting(key: "s\(index)")])
                )
            }
        )
        let hosted = await HostedView(
            HistoryList(history: content, isOneBook: false, openId: nil, onPress: { _ in })
        )
        defer { hosted.close() }
        await hosted.settle()
        let heading = "\(clock.day(dates[600])), 47 minutes"
        let stop = try #require(hosted.stop(labelled: heading), "\(hosted.tree)")
        #expect(stop.frame.minY >= 0 && stop.frame.minY < 300, "\(stop)")
        #expect(reads.count < 200, "read \(reads.count) of 1,000 days")
    }

    // MARK: - An open sitting

    @Test func aWideWindowShowsTheSittingBesideTheList() async throws {
        let observer = commands.observer()
        observer.apply(HistoryFixture.ready())
        let hosted = await host(observer, size: CGSize(width: 1_100, height: 1_000))
        defer { hosted.close() }
        // Opened once the window has its width, as a tap does: before that, neither a sheet nor a pane is right.
        observer.open("s1")
        observer.apply(HistoryFixture.ready(opened: HistoryFixture.detail()))
        await hosted.settle()
        #expect(hosted.stop(labelled: "Sheet Grabber") == nil, "\(hosted.tree)")
        let row = try #require(hosted.stops(labelContaining: "47 minutes listened").first, "\(hosted.tree)")
        #expect(row.isSelected, "\(hosted.tree)")
        let play = try #require(hosted.stop(labelled: "Play from Where You Stopped"), "\(hosted.tree)")
        #expect(play.frame.minX >= row.frame.maxX, "\(hosted.tree)")
        // Pressing the open row again closes it.
        #expect(hosted.activate(labelled: row.label))
        await hosted.settle()
        #expect(hosted.stop(labelled: "Play from Where You Stopped") == nil, "\(hosted.tree)")
    }

    @Test func aPaneNeedsRoomForTheListToo() {
        #expect(HistoryLayout.paneWidth(forWidth: 393) == nil)
        #expect(HistoryLayout.paneWidth(forWidth: 744) == nil)
        #expect(HistoryLayout.paneWidth(forWidth: 820) == 380)
        #expect(HistoryLayout.paneWidth(forWidth: 1_100) == 440)
        #expect(HistoryLayout.paneWidth(forWidth: 1_100, isLargeText: true) == nil)
    }

    private func hostDetail(
        _ observer: ListeningHistoryObserver,
        of sitting: HistorySitting = HistoryFixture.sitting(),
        size: CGSize = CGSize(width: 393, height: 1_100),
        dynamicTypeSize: DynamicTypeSize = .large
    ) async -> HostedView {
        await HostedView(
            SittingDetailView(
                detail: SittingDetail(from: HistoryFixture.detail(of: sitting)),
                clock: HistoryFixture.clock(),
                observer: observer
            ),
            size: size,
            dynamicTypeSize: dynamicTypeSize
        )
    }

    @Test func everyPlaceInTheSittingPlays() async throws {
        let hosted = await hostDetail(commands.observer())
        defer { hosted.close() }
        let place = try #require(
            hosted.stop(labelled: "Play from chapter 12, 4 minutes 2 seconds"), "\(hosted.tree)"
        )
        #expect(place.frame.width >= TapTarget.minimum && place.frame.height >= TapTarget.minimum, "\(place)")
        #expect(hosted.activate(labelled: "Play from chapter 13, the beginning"), "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Play from Where You Stopped"), "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Play from Where You Started"), "\(hosted.tree)")
        #expect(commands.plays.map(\.spot.chapterNumber) == [13, 14, 12])
        #expect(commands.plays.map(\.asksFirst) == [true, true, true])
    }

    @Test func aHeldBookSaysWhyItCantPlay() async {
        let held = HistoryFixture.sitting(book: HistoryFixture.book(isHeld: true))
        let hosted = await hostDetail(commands.observer(), of: held)
        defer { hosted.close() }
        #expect(hosted.stops(labelContaining: "waiting for an admin's review").count == 1, "\(hosted.tree)")
        #expect(hosted.stops(labelContaining: "Play from").isEmpty, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "All Listening for This Book") != nil, "\(hosted.tree)")
    }

    @Test func oneBooksHistoryHasNoLinkToItself() async {
        let hosted = await hostDetail(commands.observer(bookId: "orbit"))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "All Listening for This Book") == nil, "\(hosted.tree)")
    }

    @Test func allListeningClosesTheSittingAndOpensTheBooksHistory() async {
        var opened: [ListeningHistoryDestination] = []
        let hosted = await HostedView(
            SittingDetailView(
                detail: SittingDetail(from: HistoryFixture.detail()),
                clock: HistoryFixture.clock(),
                observer: commands.observer()
            )
            .environment(\.openListeningHistory, { opened.append($0) }),
            size: CGSize(width: 393, height: 1_100)
        )
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "All Listening for This Book"), "\(hosted.tree)")
        #expect(commands.closeCount == 1)
        #expect(opened == [ListeningHistoryDestination(bookId: "orbit")])
    }

    // MARK: - The largest text

    @Test func theLargestTextStaysOnTheScreen() async {
        let observer = commands.observer()
        observer.apply(HistoryFixture.ready())
        let list = await host(
            observer, size: CGSize(width: 375, height: 1_600), dynamicTypeSize: .accessibility5, appearance: .dark
        )
        defer { list.close() }
        #expect(!list.stops(labelContaining: "The Long Orbit").isEmpty, "\(list.tree)")
        expectOnScreen(list)

        let detail = await hostDetail(
            commands.observer(), size: CGSize(width: 375, height: 800), dynamicTypeSize: .accessibility5
        )
        defer { detail.close() }
        #expect(detail.scrollsVertically)
        expectOnScreen(detail)
    }

    private func expectOnScreen(_ hosted: HostedView) {
        for stop in hosted.stops {
            #expect(stop.frame.minX >= -0.5 && stop.frame.maxX <= hosted.window.bounds.width + 0.5, "\(stop)")
        }
    }
}
