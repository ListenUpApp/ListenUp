import Testing
import UIKit
@preconcurrency import Shared
@testable import ListenUp

/// The observer publishes the recent books as the app icon's quick actions, and clears them on
/// sign-out. The loader and the sink are injected, so no Koin and no `UIApplication` are involved.
@Suite("RecentBookShortcutsObserver")
struct RecentBookShortcutsObserverTests {
    private let bundleID = "com.example.listenup"

    private final class Sink {
        var published: [UIApplicationShortcutItem]?
    }

    private func recentBook(part: BookPartInProgress?) -> ContinueListeningBook {
        ContinueListeningBook(
            bookId: "b1", title: "Winter Tales", authorNames: "Hans Andersen", narratorNames: nil, narratedByAi: false,
            coverPath: nil, coverHash: nil, currentPositionMs: 1, totalDurationMs: 2, lastPlayedAtMs: 0,
            isDownloaded: false, part: part
        )
    }

    private func makeObserver(sink: Sink, loading books: [RecentBook]) -> RecentBookShortcutsObserver {
        RecentBookShortcutsObserver(
            bundleIdentifier: bundleID,
            loadRecentBooks: { books },
            publish: { sink.published = $0 }
        )
    }

    @Test func refreshPublishesTheRecentBooksAsItems() async {
        let sink = Sink()
        let observer = makeObserver(
            sink: sink,
            loading: [RecentBook(id: "a", title: "A", detail: "X"), RecentBook(id: "b", title: "B", detail: "Y")]
        )

        await observer.refresh()

        #expect(sink.published?.map(\.localizedTitle) == ["A", "B"])
    }

    @Test func aBookLeftInAStoryIsListedAsThatStory() {
        let inStory = RecentBook(from: recentBook(part: BookPartInProgress(
            part: BookPart(entryId: "e1", name: "The Snow Queen"), percent: 40, remainingMs: 60_000
        )))
        #expect(inStory == RecentBook(
            id: "b1", title: "The Snow Queen", detail: String(localized: .partFrom("Winter Tales"))
        ))
        #expect(RecentBook(from: recentBook(part: nil))
            == RecentBook(id: "b1", title: "Winter Tales", detail: "Hans Andersen"))
    }

    @Test func clearPublishesAnEmptyList() async {
        let sink = Sink()
        let observer = makeObserver(sink: sink, loading: [RecentBook(id: "a", title: "A", detail: "X")])
        await observer.refresh()

        observer.clear()

        #expect(sink.published?.isEmpty == true)
    }

    @Test func refreshWithNoBooksPublishesAnEmptyList() async {
        let sink = Sink()
        let observer = makeObserver(sink: sink, loading: [])

        await observer.refresh()

        #expect(sink.published?.isEmpty == true)
    }
}
