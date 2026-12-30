import Observation
import UIKit
@preconcurrency import Shared

/// Keeps the app icon's long-press list showing the four most recent books.
///
/// The loader and the sink are injected (production reads the shared `HomeRepository` and writes
/// `UIApplication.shared.shortcutItems`), so the observer is tested without Koin or UIKit.
/// Callers follow Continue Listening while someone is signed in, as Android's launcher shortcuts do, and
/// `clear()` on sign-out.
@Observable
final class RecentBookShortcutsObserver {
    private let bundleIdentifier: String
    private let loadRecentBooks: @MainActor () async -> [RecentBook]
    private let publish: @MainActor ([UIApplicationShortcutItem]) -> Void
    /// Continue Listening while it is followed: another book, or another story of one, changes the list.
    private var following: FlowBridge?

    init(
        bundleIdentifier: String = Bundle.main.bundleIdentifier ?? "com.calypsan.listenup.client.ios",
        loadRecentBooks: @escaping @MainActor () async -> [RecentBook] = RecentBookShortcutsObserver.loadFromHome,
        publish: @escaping @MainActor ([UIApplicationShortcutItem]) -> Void = { items in
            UIApplication.shared.shortcutItems = items
        }
    ) {
        self.bundleIdentifier = bundleIdentifier
        self.loadRecentBooks = loadRecentBooks
        self.publish = publish
    }

    /// Re-reads the recent books and publishes them as quick actions.
    func refresh() async { show(await loadRecentBooks()) }

    /// Publishes `books` as quick actions.
    func show(_ books: [RecentBook]) {
        publish(RecentBookQuickActions.items(for: books, bundleIdentifier: bundleIdentifier))
    }

    /// Removes the quick actions (sign-out): a signed-out device must not list someone's books.
    func clear() {
        stopFollowing()
        publish([])
    }

    /// Publishes `repository`'s recent books now, and again whenever they or their names change. Idempotent.
    func follow(_ repository: HomeRepository) {
        guard following == nil else { return }
        let bridge = FlowBridge()
        following = bridge
        bridge.bind(repository.observeRecentBooks(limit: Int32(RecentBookQuickActions.maxItems))) { [weak self] books in
            self?.show(books.map(RecentBook.init(from:)))
        }
    }

    func stopFollowing() {
        following?.cancelAll()
        following = nil
    }

    /// The production loader. `getRecentBooksOrEmpty` folds the `AppResult` in Kotlin; Swift never
    /// awaits one. Mapped to native values here, off the UIKit path.
    static func loadFromHome() async -> [RecentBook] {
        let limit = Int32(RecentBookQuickActions.maxItems)
        let books = (try? await Dependencies.shared.homeRepository.getRecentBooksOrEmpty(limit: limit)) ?? []
        return books.map(RecentBook.init(from:))
    }
}

extension RecentBook {
    init(from book: ContinueListeningBook) {
        self.init(
            id: book.bookId,
            title: book.shownTitle,
            detail: book.note.flatMap { PartLine.from($0) } ?? book.authorNames
        )
    }
}
