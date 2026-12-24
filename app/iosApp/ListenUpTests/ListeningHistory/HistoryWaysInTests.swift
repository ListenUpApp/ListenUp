import Foundation
import SwiftUI
import Testing
@testable import ListenUp

/// The ways into the listening history: Home's card and the book page. The profile's row is in `ProfileActionsTests`.
@Suite("Ways into the listening history", .serialized)
struct HistoryWaysInTests {
    private static let week = [
        DayBar(dayOffset: 0, isoDayOfWeek: 2, seconds: 4_200, date: "2026-12-22"),
        DayBar(dayOffset: 1, isoDayOfWeek: 1, seconds: 60, date: "2026-12-21"),
        DayBar(dayOffset: 2, isoDayOfWeek: 7, seconds: 0, date: "2026-12-20"),
        DayBar(dayOffset: 3, isoDayOfWeek: 6, seconds: 5_400, date: "2026-12-19"),
        DayBar(dayOffset: 4, isoDayOfWeek: 5, seconds: 0, date: "2026-12-18"),
        DayBar(dayOffset: 5, isoDayOfWeek: 4, seconds: 1_800, date: "2026-12-17"),
        DayBar(dayOffset: 6, isoDayOfWeek: 3, seconds: 900, date: "2026-12-16")
    ]

    private static let stats = HomeStatsData(
        listenTimeLabel: "3h 26m", days: week, maxDaySeconds: 5_400, genres: [], hasGenreData: false, bestStreakDays: 12
    )

    /// Hosts `content` in a stack and hands every pushed history to `onPush`.
    private func host(
        _ content: some View,
        dynamicTypeSize: DynamicTypeSize = .large,
        onPush: @escaping ([ListeningHistoryDestination]) -> Void = { _ in }
    ) async -> HostedView {
        await HostedView(
            NavigationStack(path: Binding(get: { [ListeningHistoryDestination]() }, set: { onPush($0) })) {
                ScrollView { content.padding(Spacing.m) }
                    .navigationDestination(for: ListeningHistoryDestination.self) { _ in Text("History") }
            },
            dynamicTypeSize: dynamicTypeSize
        )
    }

    @Test func aBarOpensItsDay() async throws {
        var pushed: [ListeningHistoryDestination] = []
        let hosted = await host(HomeStatsCard(statsPhase: .data(Self.stats)), onPush: { pushed = $0 })
        defer { hosted.close() }
        let saturday = Calendar.autoupdatingCurrent.standaloneWeekdaySymbols[6]
        let label = "\(saturday), 1 hour 30 minutes. Open this day"
        let bar = try #require(hosted.stop(labelled: label), "\(hosted.tree)")
        #expect(bar.isButton)
        #expect(bar.frame.width >= TapTarget.minimum && bar.frame.height >= TapTarget.minimum, "\(bar)")
        #expect(hosted.activate(labelled: label))
        #expect(pushed == [ListeningHistoryDestination(openAt: "2026-12-19")])
    }

    @Test func aDayWithoutListeningOpensNothing() async throws {
        let hosted = await host(HomeStatsCard(statsPhase: .data(Self.stats)))
        defer { hosted.close() }
        let friday = Calendar.autoupdatingCurrent.standaloneWeekdaySymbols[5]
        let stub = try #require(hosted.stop(labelled: "\(friday), nothing"), "\(hosted.tree)")
        #expect(!stub.isButton)
    }

    @Test func theFooterOpensTheHistoryAtTheTop() async {
        var pushed: [ListeningHistoryDestination] = []
        let hosted = await host(HomeStatsCard(statsPhase: .data(Self.stats)), onPush: { pushed = $0 })
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Leaderboard")?.isButton == true, "\(hosted.tree)")
        #expect(hosted.activate(labelled: "History"), "\(hosted.tree)")
        #expect(pushed == [ListeningHistoryDestination()])
    }

    @Test func theCardFitsTheLargestText() async {
        let hosted = await host(HomeStatsCard(statsPhase: .data(Self.stats)), dynamicTypeSize: .accessibility5)
        defer { hosted.close() }
        #expect(hosted.stops(labelContaining: "Open this day").count == 5, "\(hosted.tree)")
        for stop in hosted.stops {
            #expect(stop.frame.minX >= -0.5 && stop.frame.maxX <= hosted.window.bounds.width + 0.5, "\(stop)")
        }
    }

    @Test func theBookPageOpensThatBooksHistory() async throws {
        var pushed: [ListeningHistoryDestination] = []
        let link = BookListeningLink(bookId: "orbit", totals: ListenedTotals(sittings: 14, listenedMs: 28_500_000))
        let hosted = await host(link, onPush: { pushed = $0 })
        defer { hosted.close() }
        let stop = try #require(hosted.stops(labelContaining: "Your Listening").first, "\(hosted.tree)")
        #expect(stop.isButton)
        #expect(stop.label.contains("14 sittings · 7h 55m"), "\(stop)")
        #expect(stop.frame.height >= TapTarget.minimum)
        #expect(hosted.activate(labelled: stop.label))
        #expect(pushed == [ListeningHistoryDestination(bookId: "orbit")])
    }

    /// A saved stack brings the history back where it was.
    @Test func theDestinationSurvivesBeingSaved() throws {
        for destination in [
            ListeningHistoryDestination(),
            ListeningHistoryDestination(bookId: "orbit"),
            ListeningHistoryDestination(openAt: "2026-12-19")
        ] {
            let data = try JSONEncoder().encode(destination)
            #expect(try JSONDecoder().decode(ListeningHistoryDestination.self, from: data) == destination)
        }
    }
}
