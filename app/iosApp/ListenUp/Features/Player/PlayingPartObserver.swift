import Foundation
@preconcurrency import Shared

/// Which part of the loaded book plays, what its end offers, and the way back to one that was left. The shared
/// `PlayingPartViewModel` decides all of it. The player has one, for as long as its profile is open.
@Observable
final class PlayingPartObserver {
    private var heard: (state: PartState, bookId: String?) = (.wholeBook, nil)

    /// Nil where nobody asks about parts here: a detached player, and the television's, which has its own.
    private let viewModel: PlayingPartViewModel?
    private let bridge = FlowBridge()
    /// Goes on after a part, and asks first where that would lose a place.
    let storyStarter: PartStarterObserver

    /// One that only ever says the book itself plays.
    init() {
        viewModel = nil
        storyStarter = PartStarterObserver(commands: .nothing)
    }

    init(viewModel: PlayingPartViewModel, answers: PartStarterViewModel) {
        self.viewModel = viewModel
        storyStarter = PartStarterObserver(answeringWith: answers) { viewModel.playNext(askFirst: true) }
        bridge.own(viewModel)
        bridge.bind(viewModel.uiState) { [weak self] in self?.heard = PartState.read($0) }
        bridge.bind(viewModel.storyStarts) { [weak self] in self?.storyStarter.apply($0) }
    }

    #if DEBUG
    /// Frozen at `state` and bound to nothing, for a detached player.
    init(showing state: PartState, of bookId: String?) {
        viewModel = nil
        storyStarter = PartStarterObserver(commands: .nothing)
        heard = (state, bookId)
    }
    #endif

    /// The state for `bookId`. It and the loaded book are read one after the other, so may differ for a moment.
    func state(of bookId: String?) -> PartState { heard.bookId == bookId ? heard.state : .wholeBook }

    // MARK: - Actions

    /// Plays from chapter `index` of the book. One outside the part leaves it, with a way back.
    func goToChapter(_ index: Int) { viewModel?.goToChapter(index: Int32(index)) }
    func returnToPart() { viewModel?.returnToPart() }

    func perform(_ action: PartEndedAction) {
        switch action {
        case .playNext:
            if case .ended(let ended) = heard.state { storyStarter.playNext(of: ended.next?.book.title) }
        case .keepPlaying: viewModel?.keepPlayingTheBook()
        case .markBookFinished: viewModel?.markBookFinished()
        case .undoBookFinished: viewModel?.undoMarkBookFinished()
        case .listenAgain: viewModel?.listenAgain()
        }
    }

    /// The page that asked whether the book is finished was closed.
    func leaveEnding() { viewModel?.leaveEnding() }

    /// The listener may not come back to that page: what they marked is saved.
    func keepMark() { viewModel?.keepMark() }

    /// Ends with the profile it belongs to.
    func release() {
        storyStarter.release()
        bridge.release()
    }
}
