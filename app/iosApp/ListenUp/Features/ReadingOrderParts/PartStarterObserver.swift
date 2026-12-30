import Foundation
@preconcurrency import Shared

/// Plays a part of a book from a reading order. A book has one saved place, so before a start would lose it, this asks.
///
/// The ViewModel is reached through `PartStarterCommands`, so a test can stand in for it: the shared class can't be
/// built outside its own module.
@Observable
final class PartStarterObserver {
    /// Asked when playing would lose the listener's place in the book, until it is answered.
    private(set) var question: LostPlaceQuestion?
    /// Counts the parts started, for a sheet to close on each.
    private(set) var startCount = 0

    /// The book of the part asked for last, which the question names.
    private var bookTitle: String?
    /// Whether a start may still turn into a question: looking the place up can take a moment.
    private var mayAsk = false

    private let commands: PartStarterCommands
    private let announce: @MainActor (String) -> Void
    private let bridge = FlowBridge()

    init(
        commands: PartStarterCommands, announce: @escaping @MainActor (String) -> Void = VoiceOverAnnouncement.post
    ) {
        self.commands = commands
        self.announce = announce
    }

    convenience init(viewModel: PartStarterViewModel) {
        self.init(commands: PartStarterCommands(
            play: { viewModel.play(entryId: $0, askFirst: $1) },
            startOver: { viewModel.startOver(entryId: $0) }
        ))
        follow(viewModel)
    }

    /// For what goes on after an end. `playNext` asks the player, whose own events the caller hands to `apply`; the
    /// answer to a question is `viewModel`'s, which plays the very part that was named.
    convenience init(answeringWith viewModel: PartStarterViewModel, playNext: @escaping () -> Void) {
        self.init(commands: PartStarterCommands(
            playNext: playNext, answer: { viewModel.play(entryId: $0, askFirst: false) }
        ))
        follow(viewModel)
    }

    private func follow(_ viewModel: PartStarterViewModel) {
        bridge.own(viewModel)
        bridge.bind(viewModel.events) { [weak self] in self?.apply($0) }
    }

    /// Ends with the profile it belongs to.
    func release() { bridge.release() }

    /// Plays the part of `bookTitle` from where the listener left it, else from its beginning.
    func play(_ entryId: String, of bookTitle: String?) {
        self.bookTitle = bookTitle
        mayAsk = true
        commands.play(entryId, true)
    }

    /// Plays what the end of a book or of a part goes on with. The shared player knows which part that is.
    func playNext(of bookTitle: String?) { play("", of: bookTitle) }

    /// Plays the part from its beginning. The caller has asked.
    func startOver(_ entryId: String) { commands.startOver(entryId) }

    /// The listener gives up the place the question named.
    func playAnyway(_ question: LostPlaceQuestion) {
        self.question = nil
        commands.play(question.entryId, false)
    }

    /// The listener keeps their place, or has left. A question still on its way isn't asked any more.
    func dismissQuestion() {
        mayAsk = false
        question = nil
    }

    func apply(_ event: any PartStarterEvent) {
        switch event.sealedType() {
        case .started(let type):
            startCount += 1
            let jump = type.value.undo
            // No button offers the way back, so the next start mustn't go back past this one.
            guard let left = type.value.left else { return jump.letGo() }
            let words = PartText.playing(type.value.name, left: HistorySpot(from: left))
            // Said only once it is true: with the server out of reach the player reports that instead. What is let go
            // of can't be waited for, so that comes after.
            Task { [announce] in
                if (try? await jump.awaitPlaying()) == true { announce(words) }
                jump.letGo()
            }
        case .wouldLosePlace(let type):
            guard mayAsk else { return }
            mayAsk = false
            let warning = type.value
            question = LostPlaceQuestion(
                entryId: warning.entryId, name: warning.name, bookTitle: bookTitle,
                lost: HistorySpot(from: warning.lost)
            )
        }
    }
}

/// What starting a part asks of the shared ViewModel.
struct PartStarterCommands {
    /// Play a part; true asks first when a place would be lost.
    let play: (String, Bool) -> Void
    let startOver: (String) -> Void
}

extension PartStarterCommands {
    /// For what goes on after an end: whatever comes next there, asking first. By the answer something else may be next,
    /// so that goes by the part the question named. Nothing is started over.
    init(playNext: @escaping () -> Void, answer: @escaping (_ entryId: String) -> Void) {
        self.init(
            play: { entryId, asksFirst in if asksFirst { playNext() } else { answer(entryId) } }, startOver: { _ in }
        )
    }

    /// For a player that is bound to nothing.
    static var nothing: PartStarterCommands { PartStarterCommands(playNext: {}, answer: { _ in }) }
}
