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
        bridge.own(viewModel)
        bridge.bind(viewModel.events) { [weak self] in self?.apply($0) }
    }

    /// Plays the part of `bookTitle` from where the listener left it, else from its beginning.
    func play(_ entryId: String, of bookTitle: String?) {
        self.bookTitle = bookTitle
        commands.play(entryId, true)
    }

    /// Plays the part from its beginning. The caller has asked.
    func startOver(_ entryId: String) { commands.startOver(entryId) }

    /// The listener gives up the place the question named.
    func playAnyway(_ question: LostPlaceQuestion) {
        self.question = nil
        commands.play(question.entryId, false)
    }

    func dismissQuestion() { question = nil }

    func apply(_ event: any PartStarterEvent) {
        switch event.sealedType() {
        case .started(let type):
            startCount += 1
            guard let left = type.value.left else { return }
            let words = PartText.playing(type.value.name, left: HistorySpot(from: left))
            let jump = type.value.undo
            // Said only once it is true: with the server out of reach the player reports that instead.
            Task { [announce] in
                guard (try? await jump.awaitPlaying()) == true else { return }
                announce(words)
            }
        case .wouldLosePlace(let type):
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

/// "Play Low Water?" / "You're at Ch 31 · 12:40 in Winter Tales now."
struct LostPlaceQuestion: Equatable {
    let entryId: String
    let name: String
    let bookTitle: String?
    /// The listener's place in the book, which playing the part overwrites.
    let lost: HistorySpot
}
