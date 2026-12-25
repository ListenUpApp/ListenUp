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

    /// How much further than the time that passed a playing book must have moved to count as moved by the listener.
    static let moveIsNoticedFrom: TimeInterval = 10

    /// How long a cover that could not be had is left alone: an offline phone must not try every minute of a book.
    static let coverIsRetriedAfter: TimeInterval = 15 * 60

    private let store: WidgetSnapshotStore?
    private let loadCover: @MainActor (WidgetCover) async -> Data?
    private let redraw: @MainActor (Redraw) -> Void
    private let speed: @MainActor () -> Double
    private let now: @MainActor () -> Date
    private let bridge = FlowBridge()

    /// The snapshot the widgets have, starting from the one an earlier process left.
    private var written: WidgetSnapshot?
    private var lastRedraw: Date?
    /// Whether nobody is signed in, as far as has been heard; until this process has heard, as the last one left it.
    private(set) var isSignedOut: Bool
    /// When each cover the widgets still lack was last asked for.
    private var askedCovers: [String: Date] = [:]

    init(
        store: WidgetSnapshotStore?,
        loadCover: @escaping @MainActor (WidgetCover) async -> Data? = { await WidgetCoverImage.jpeg(for: $0) },
        redraw: @escaping @MainActor (Redraw) -> Void = { NowListeningFeed.askSystemToRedraw($0) },
        speed: @escaping @MainActor () -> Double = { Double(Dependencies.shared.playerObserver.playbackSpeed) },
        now: @escaping @MainActor () -> Date = { Date() }
    ) {
        self.store = store
        self.loadCover = loadCover
        self.redraw = redraw
        self.speed = speed
        self.now = now
        let left = store?.read()
        written = left
        isSignedOut = left?.content == .signedOut
    }

    /// Follows the open profile's shared flow, until `stop`.
    func start() {
        guard store != nil else {
            Log.warning("No App Group in this build, so the widgets stay empty")
            return
        }
        bridge.bind(KoinHelper.shared.observeNowListening()) { [weak self] nowListening in
            self?.show(WidgetContent(nowListening), covers: WidgetCover.all(in: nowListening))
        }
    }

    /// Stops following. The widgets keep what they show until the next `start` hears from the profile opened then, or
    /// `askForProfile`.
    func stop() {
        bridge.cancelAll()
        askedCovers = [:]
    }

    /// Nobody's library is open, so the widgets show nobody's book.
    func askForProfile() { show(.chooseProfile) }

    /// Writes `content` for the widgets, and fetches those of its `covers` they do not have yet.
    func show(_ content: WidgetContent, covers: [WidgetCover] = []) {
        guard let store else { return }
        let previous = written
        isSignedOut = content == .signedOut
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
        redrawIfNeeded(from: previous, to: snapshot)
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

    /// iOS is ending the app, which stops its audio: nothing would take a "playing" back.
    func appWillTerminate() {
        guard let written, written.content.isPlaying else { return }
        show(written.content.paused)
    }

    private func redrawIfNeeded(from previous: WidgetSnapshot?, to snapshot: WidgetSnapshot) {
        let content = snapshot.content
        let isUnchanged = previous?.content == content
        let isOnlyTime = isUnchanged || previous.map { content.differsOnlyInTime(from: $0.content) } ?? false
        if isOnlyTime {
            if content.isPlaying {
                if !isRedrawDue, !hasBeenMoved(from: previous, to: snapshot) { return }
            } else if isUnchanged {
                return
            }
        }
        lastRedraw = now()
        redraw(isOnlyTime ? .widgets : .widgetsAndControl)
    }

    private var isRedrawDue: Bool {
        guard let lastRedraw else { return true }
        return now().timeIntervalSince(lastRedraw) >= Self.playingIsRedrawnAfter
    }

    /// Whether the listener moved a playing book, by a skip, a scrub or another device, rather than listened to it:
    /// it went back, or clearly further than the time between the two snapshots.
    private func hasBeenMoved(from previous: WidgetSnapshot?, to snapshot: WidgetSnapshot) -> Bool {
        guard let previous, let before = previous.content.listening, let after = snapshot.content.listening
        else { return false }
        let moved = TimeInterval(before.book.timeLeft.milliseconds - after.book.timeLeft.milliseconds) / 1_000
        let listened = snapshot.writtenAt.timeIntervalSince(previous.writtenAt) * speed()
        return moved < 0 || moved > listened + Self.moveIsNoticedFrom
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
            var haveOthersArrived = false
            for cover in missing {
                guard let jpeg = await loadCover(cover) else { continue }
                askedCovers[cover.name] = nil
                // The listener may have signed out, or moved on, while it was on its way.
                guard isShown(cover) else { continue }
                do {
                    try store.writeCover(jpeg, named: cover.name)
                    // The book itself is what the widget is about, so it does not wait for the rows under it.
                    if cover.name == written?.content.listening?.book.cover {
                        redraw(.widgets)
                    } else {
                        haveOthersArrived = true
                    }
                } catch {
                    Log.error("Could not write a widget's cover", error: error)
                }
            }
            if haveOthersArrived { redraw(.widgets) }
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
