import Foundation
import ListenupContract
@preconcurrency import Shared

/// The player of the open library: what plays, and whether its page is on the screen.
@Observable
final class TelevisionPlayer {
    /// Whether the player's page is open. The book plays on without it.
    var isOpen = false {
        didSet {
            guard oldValue, !isOpen else { return }
            parts.leaveEnding()
            storyStarter.dismissQuestion()
            observer.storyStarter.dismissQuestion()
        }
    }
    /// Whether they asked to sign in again from the player.
    var isSigningIn = false

    /// The part of the loaded book that plays, if it is not the book itself.
    var part: PartState { heard.bookId == observer.currentBookId ? heard.state : .wholeBook }

    let observer: PlayerObserver
    /// Goes on after a part, and asks first where that would lose a place.
    let storyStarter: PartStarterObserver
    private let coordinator: PlayerCoordinator
    private let parts: PlayingPartViewModel
    private let bridge = FlowBridge()
    /// It and the loaded book are read one after the other, and may be a book apart for a moment.
    private var heard: (state: PartState, bookId: String?) = (.wholeBook, nil)

    /// Observed, so that a page which asked whether a book plays before there was a player hears of the player.
    @Observable
    final class Slot {
        var player: TelevisionPlayer?
    }

    private static let slot = Slot()
    private static var open: TelevisionPlayer? {
        get { slot.player }
        set { slot.player = newValue }
    }

    /// The open library's player, made when it is first asked for.
    static var current: TelevisionPlayer {
        if let open { return open }
        let player = TelevisionPlayer()
        open = player
        return player
    }

    /// Whether a book plays, or is about to. Asking makes no player.
    static var isListening: Bool { open?.observer.isPlaybackActive ?? false }

    /// The player, while a book plays in it or is paused. Asking makes none.
    static var holdingBook: TelevisionPlayer? {
        guard let open, open.observer.currentBookId != nil else { return nil }
        let state = open.observer.snapshot
        return state.isFinished || state.isErrored ? nil : open
    }

    /// Home's card of the book in the player, while there is something of it to go on with. Asking makes no player.
    static var loadedCard: HomeCard? {
        guard let open, open.observer.currentBookId != nil else { return nil }
        return .loaded(open.observer.loadedBook, part: open.part.part?.name, in: open.observer.snapshot)
    }

    /// Plays or pauses the book in the player. Without a player there is nothing to play, and none is made.
    static func togglePlayback() { open?.observer.togglePlayback() }

    /// Saves the place and ends the player, as the library it belongs to closes.
    static func close() async {
        guard let player = open else { return }
        open = nil
        player.isOpen = false
        player.storyStarter.release()
        player.observer.storyStarter.release()
        player.bridge.release()
        await player.coordinator.close()
    }

    static func savePosition() async {
        open?.parts.keepMark()
        await open?.coordinator.saveCurrentPosition()
    }

    private init() {
        let shared = KoinHelper.shared
        coordinator = PlayerCoordinator(
            kotlinEngine: shared.getNativePlayerEngine(), reporter: shared.getPlaybackProgressReporter(),
            preferences: shared.getPlaybackPreferences(),
            bandwidthCoordinator: shared.getPlaybackBandwidthCoordinator()
        )
        observer = PlayerObserver(
            viewModel: shared.getPlayerViewModel(), coordinator: coordinator,
            answers: shared.getPartStarterViewModel()
        )
        let parts = shared.getPlayingPartViewModel()
        self.parts = parts
        storyStarter = PartStarterObserver(answeringWith: shared.getPartStarterViewModel()) {
            parts.playNext(askFirst: true)
        }
        bridge.own(parts)
        bridge.bind(parts.uiState) { [weak self] in self?.heard = PartState.read($0) }
        bridge.bind(parts.storyStarts) { [weak self] in self?.storyStarter.apply($0) }
    }

    // MARK: - Playing

    /// Plays a book from where they were and opens the player. One that plays already goes on.
    func play(_ bookId: String) {
        if observer.currentBookId == bookId, observer.isPlaybackActive {
            isOpen = true
        } else {
            parts.play(bookId: BookId(value: bookId)) { [weak self] in
                Task { @MainActor in self?.isOpen = true }
            }
        }
    }

    /// Plays the book itself, also when they were in a part of it, and opens the player.
    func playWholeBook(_ bookId: String) {
        observer.playWholeBook(bookId)
        isOpen = true
    }

    func play(_ bookId: String, from startMs: Int64) {
        parts.playFrom(bookId: BookId(value: bookId), startMs: startMs)
        isOpen = true
    }

    /// Plays from there, also when the book was paused.
    func goToChapter(_ index: Int) {
        parts.goToChapter(index: Int32(index))
        if !observer.isPlaybackActive { observer.primaryAction() }
    }

    // MARK: - Parts

    /// The part that playing the book as such goes on with, live.
    func observePicked(
        _ bookId: String, with bridge: FlowBridge, to sink: @escaping @MainActor (PickedPartValue?) -> Void
    ) {
        bridge.bind(parts.observePicked(bookId: BookId(value: bookId))) { picked in
            sink(picked.map { PickedPartValue(name: $0.name, leftMs: $0.leftMs) })
        }
    }

    func returnToPart() { parts.returnToPart() }
    func playNextPart() {
        if case .ended(let ended) = part { storyStarter.playNext(of: ended.next?.book.title) }
    }
    func keepPlayingTheBook() { parts.keepPlayingTheBook() }
    func listenAgainToPart() { parts.listenAgain() }
    func markBookFinished() { parts.markBookFinished() }
    func undoMarkBookFinished() { parts.undoMarkBookFinished() }
}
