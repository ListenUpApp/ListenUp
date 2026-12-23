import Foundation
@preconcurrency import Shared

/// Observes `ListeningHistoryViewModel`: the days, the sitting that is open, and the question a jump may raise.
///
/// The ViewModel is reached through `HistoryCommands`, so a test can stand in for it: the shared class can't be built
/// outside its own module.
@Observable
final class ListeningHistoryObserver {
    // MARK: - State

    private(set) var phase: HistoryPhase = .loading
    /// The sitting opened last. It outlives its closing, so a sheet on its way out does not go blank.
    private(set) var detail: SittingDetail?
    private(set) var isDetailOpen = false
    /// Asked when playing would lose the listener's place, until it is answered.
    private(set) var question: JumpQuestion?
    /// Counts the jumps made, for the screen to answer each once.
    private(set) var jumpCount = 0

    /// The book this history is of, or nil for all of them.
    let bookId: String?

    // MARK: - Dependencies

    private let commands: HistoryCommands
    private let bridge = FlowBridge()
    /// Set from the tap, not from the shared state: a state sent before a close can arrive after it, still open.
    private var wantsDetail = false

    // MARK: - Init

    init(bookId: String?, commands: HistoryCommands) {
        self.bookId = bookId
        self.commands = commands
    }

    convenience init(viewModel: ListeningHistoryViewModel, bookId: String?) {
        self.init(bookId: bookId, commands: HistoryCommands(
            open: { viewModel.open(key: $0) },
            close: { viewModel.close() },
            retry: { viewModel.retry() },
            play: { viewModel.playFrom(place: $0.place, askFirst: $1) }
        ))
        bridge.own(viewModel)
        bridge.bind(viewModel.uiState) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.events) { [weak self] in self?.apply($0) }
    }

    // MARK: - Actions

    func open(_ sittingId: String) {
        wantsDetail = true
        commands.open(sittingId)
    }

    func close() {
        wantsDetail = false
        isDetailOpen = false
        commands.close()
    }

    func retry() { commands.retry() }

    /// Plays from `spot`, asking first when that would lose the listener's place in the book.
    func play(from spot: HistorySpot) { commands.play(spot, true) }

    /// Go Back: the listener gives up the place the question named.
    func goBack(_ question: JumpQuestion) {
        self.question = nil
        commands.play(question.spot, false)
    }

    func dismissQuestion() { question = nil }

    // MARK: - Mapping

    func apply(_ state: any ListeningHistoryUiState) {
        switch state.sealedType() {
        case .loading:
            phase = .loading
            isDetailOpen = false
        case .empty:
            phase = .empty
            isDetailOpen = false
        case .error:
            phase = .error
            isDetailOpen = false
        case .ready(let ready):
            let value = ready.value
            phase = .ready(HistoryContent(from: value))
            let opened = value.opened.map { SittingDetail(from: $0) }
            if let opened, wantsDetail { detail = opened }
            isDetailOpen = wantsDetail && opened != nil
        }
    }

    func apply(_ event: any ListeningHistoryEvent) {
        switch event.sealedType() {
        case .jumped(let jumped):
            jumpCount += 1
            let place = HistoryText.place(HistorySpot(from: jumped.value.place))
            let jump = jumped.value.undo
            // Said only once it is true: with the server out of reach the player reports that instead.
            Task {
                guard (try? await jump.awaitPlaying()) == true else { return }
                VoiceOverAnnouncement.post(String(localized: .historyPlayingFrom(place)))
            }
        case .wouldLosePlace(let warning):
            question = JumpQuestion(
                spot: HistorySpot(from: warning.value.place),
                lost: HistorySpot(from: warning.value.lost)
            )
        }
    }
}

/// What the history asks of its shared ViewModel.
struct HistoryCommands {
    let open: (String) -> Void
    let close: () -> Void
    let retry: () -> Void
    /// Play from a place; true asks first when a place would be lost.
    let play: (HistorySpot, Bool) -> Void
}

/// What the history screen shows.
enum HistoryPhase {
    case loading
    case empty
    case error
    case ready(HistoryContent)
}

/// "Go back to Ch 14 · 0:31?" / "You're at Ch 15 · 12:40 now."
struct JumpQuestion: Equatable {
    /// Where playing would start.
    let spot: HistorySpot
    /// The listener's place in that book, which playing from `spot` overwrites.
    let lost: HistorySpot

    var title: String { String(localized: .historyGoBackTitleIos(HistoryText.place(spot))) }
    var message: String { String(localized: .historyGoBackMessageIos(HistoryText.place(lost))) }
}
