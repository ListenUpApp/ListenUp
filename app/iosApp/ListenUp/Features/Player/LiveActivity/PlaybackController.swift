import ListenUpActivityKit
import ListenupContract
@preconcurrency import Shared

/// The app's `PlaybackControlling` implementation — forwards playback App Intent
/// runs (Siri, Shortcuts, Control Center) to the shared player, through the app-wide `PlayerObserver`,
/// and the assistant's play, resume and sleep timer through the shared `AssistantIntents`
/// (`AssistantAnswering`), which refuse what Android's assistant refuses, in the same words.
/// Registered with `AppDependencyManager` at launch (see `ListenUpApp`).
final class PlaybackController: PlaybackControlling {

    private var player: PlayerObserver { Dependencies.shared.playerObserver }

    /// The assistant's answers, resolved per call: Koin is started after the dependency is registered.
    private let answers: @MainActor @Sendable () -> any AssistantAnswering

    init(answers: @escaping @MainActor @Sendable () -> any AssistantAnswering = {
        KoinHelper.shared.getAssistantIntents()
    }) {
        self.answers = answers
    }

    func togglePlayPause() { player.togglePlayback() }
    func skipForward() { player.skipForward() }
    func skipBackward() { player.skipBackward() }

    /// The Home Screen quick action's play: started, not waited for.
    func playBook(id: String) { player.play(bookId: id) }

    /// "Play <book> in ListenUp": answered once the book plays, or still starting, through the shared starter.
    func play(bookId: String) async throws -> StartedBook {
        let answer = try await answers().playBook(bookId: bookId)
        try refuse(answer.refusal)
        return started(answer, bookId: bookId)
    }

    func resume() async throws -> StartedBook? {
        let answer = try await answers().resume()
        try refuse(answer.refusal)
        return answer.bookId.map { started(answer, bookId: $0) }
    }

    /// The shared starter's answer for `bookId`, as Siri tells it.
    private func started(_ answer: AssistantStart, bookId: String) -> StartedBook {
        StartedBook(
            bookId: bookId,
            spokenTitle: spokenTitle(answer.bookTitle),
            isStillStarting: answer.isStillStarting
        )
    }

    /// A loaded book — restored, playing, paused, or one that can't play yet — is what a sleep timer
    /// counts down against; with nothing loaded there is nothing to time.
    var hasLoadedBook: Bool { player.isVisible }

    /// Through the shared assistant rules, so a request Android's assistant would refuse (a chapterless book's
    /// chapter end) is refused here in the same words.
    func setSleepTimer(minutes: Int?, untilEndOfChapter: Bool, resumedBookId: String?) async throws -> String {
        let answer = try await answers().setSleepTimer(
            minutes: minutes.map { Int32(clamping: $0) },
            untilEndOfChapter: untilEndOfChapter,
            resumedBookId: resumedBookId
        )
        try refuse(answer.refusal)
        return spokenTitle(answer.bookTitle)
    }
}
