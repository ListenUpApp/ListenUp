import Foundation
import ListenUpActivityKit
import WidgetKit
@preconcurrency import Shared

/// Keeps the widgets' snapshot saying what `ObserveNowListening` says, and has iOS redraw them when what they show has
/// changed.
///
/// One per process, started at every launch: the ones no screen follows too, since a widget's own button is what starts
/// some of them. The first word it hears in a new process also corrects a widget that a crash left saying "playing".
final class NowListeningFeed {
    static let shared = NowListeningFeed(store: WidgetSnapshotStore.shared)

    /// What iOS is asked to draw again.
    enum Redraw: Equatable {
        /// Only what shows time: the Control Center button does not.
        case widgets
        case widgetsAndControl
    }

    /// How often a playing book's progress is redrawn when nothing else changes. Well inside the time a widget trusts
    /// "playing" (`WidgetMoment.playingIsTrustedFor`), and free of WidgetKit's daily budget while audio runs.
    static let playingIsRedrawnAfter: TimeInterval = 15 * 60

    /// How long a cover that could not be had is left alone: an offline phone must not try every minute of a book.
    static let coverIsRetriedAfter: TimeInterval = 15 * 60

    private let store: WidgetSnapshotStore?
    private let loadCover: @MainActor (WidgetCover) async -> Data?
    private let redraw: @MainActor (Redraw) -> Void
    private let now: @MainActor () -> Date
    private let bridge = FlowBridge()

    /// The snapshot the widgets have, starting from the one an earlier process left.
    private var written: WidgetSnapshot?
    private var lastRedraw: Date?
    /// When each cover the widgets still lack was last asked for.
    private var askedCovers: [String: Date] = [:]

    init(
        store: WidgetSnapshotStore?,
        loadCover: @escaping @MainActor (WidgetCover) async -> Data? = { await WidgetCoverImage.jpeg(for: $0) },
        redraw: @escaping @MainActor (Redraw) -> Void = { NowListeningFeed.askSystemToRedraw($0) },
        now: @escaping @MainActor () -> Date = { Date() }
    ) {
        self.store = store
        self.loadCover = loadCover
        self.redraw = redraw
        self.now = now
        written = store?.read()
    }

    /// Follows the shared flow for the rest of the process.
    func start() {
        guard store != nil else {
            Log.warning("No App Group in this build, so the widgets stay empty")
            return
        }
        bridge.bind(KoinHelper.shared.observeNowListening()) { [weak self] nowListening in
            self?.show(WidgetContent(nowListening), covers: WidgetCover.all(in: nowListening))
        }
    }

    /// Writes `content` for the widgets, and fetches those of its `covers` they do not have yet.
    func show(_ content: WidgetContent, covers: [WidgetCover] = []) {
        guard let store else { return }
        let previous = written?.content
        let snapshot = WidgetSnapshot(content: content, writtenAt: now())
        do {
            try store.write(snapshot)
            written = snapshot
        } catch {
            // What the widgets had may be about someone who has just signed out, so it goes rather than stays.
            Log.error("Could not write the widgets' snapshot", error: error)
            try? store.removeAll()
            written = nil
            redraw(.widgetsAndControl)
            return
        }
        redrawIfNeeded(from: previous, to: content)
        fetchMissing(covers, into: store)
    }

    /// Returns once the snapshot says whether a book plays, or after `limit` if it does not come to that.
    func waitUntilWritten(isPlaying: Bool, within limit: Duration = .seconds(1)) async {
        guard store != nil else { return }
        let deadline = ContinuousClock.now + limit
        while written?.content.isPlaying != isPlaying, ContinuousClock.now < deadline, !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(20))
        }
    }

    private func redrawIfNeeded(from previous: WidgetContent?, to content: WidgetContent) {
        let isOnlyTime = previous.map { $0 == content || content.differsOnlyInTime(from: $0) } ?? false
        if isOnlyTime {
            if content.isPlaying {
                if let lastRedraw, now().timeIntervalSince(lastRedraw) < Self.playingIsRedrawnAfter { return }
            } else if previous == content {
                return
            }
        }
        lastRedraw = now()
        redraw(isOnlyTime ? .widgets : .widgetsAndControl)
    }

    // MARK: - Covers

    private func fetchMissing(_ covers: [WidgetCover], into store: WidgetSnapshotStore) {
        let missing = covers.filter { cover in
            guard !store.hasCover(cover.name) else { return false }
            guard let asked = askedCovers[cover.name] else { return true }
            return now().timeIntervalSince(asked) >= Self.coverIsRetriedAfter
        }
        guard !missing.isEmpty else { return }
        for cover in missing { askedCovers[cover.name] = now() }
        Task {
            var hasArrived = false
            for cover in missing {
                guard let jpeg = await loadCover(cover) else { continue }
                askedCovers[cover.name] = nil
                // The listener may have signed out, or moved on, while it was on its way.
                guard isShown(cover) else { continue }
                do {
                    try store.writeCover(jpeg, named: cover.name)
                    hasArrived = true
                } catch {
                    Log.error("Could not write a widget's cover", error: error)
                }
            }
            if hasArrived { redraw(.widgets) }
        }
    }

    private func isShown(_ cover: WidgetCover) -> Bool {
        guard let listening = written?.content.listening else { return false }
        return ([listening.book] + listening.upNext).contains { $0.cover == cover.name }
    }

    static func askSystemToRedraw(_ redraw: Redraw) {
        WidgetCenter.shared.reloadTimelines(ofKind: WidgetKinds.nowListening)
        if redraw == .widgetsAndControl {
            ControlCenter.shared.reloadControls(ofKind: WidgetKinds.nowListeningControl)
        }
    }
}
