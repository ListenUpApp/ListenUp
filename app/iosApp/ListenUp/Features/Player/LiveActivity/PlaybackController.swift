import ListenUpActivityKit
import ListenupContract
import Observation
import UIKit
@preconcurrency import Shared

/// The app's `PlaybackControlling` implementation — forwards playback App Intent
/// runs (Siri, Shortcuts, Control Center) to the shared player, through the app-wide `PlayerObserver`,
/// and the assistant's play, resume and sleep timer through the shared `AssistantIntents`
/// (`AssistantAnswering`), which refuse what Android's assistant refuses, in the same words.
/// Registered with `AppDependencyManager` at launch (see `ListenUpApp`).
final class PlaybackController: PlaybackControlling {

    /// The assistant's answers, resolved per call: Koin is started after the dependency is registered.
    private let answers: @MainActor @Sendable () -> any AssistantAnswering
    private let currentPlayer: @MainActor @Sendable () -> PlayerObserver
    /// Keeps the app running until the task it is given ends.
    private let keepRunning: @MainActor @Sendable (Task<Void, Never>) -> Void
    /// Returns once the widgets' snapshot says whether a book plays, or soon after if it never does.
    private let widgetsSay: @MainActor @Sendable (_ isPlaying: Bool) async -> Void

    init(
        answers: @escaping @MainActor @Sendable () -> any AssistantAnswering = { Dependencies.shared.assistantIntents },
        player: @escaping @MainActor @Sendable () -> PlayerObserver = { Dependencies.shared.playerObserver },
        keepRunning: @escaping @MainActor @Sendable (Task<Void, Never>) -> Void = { settled in
            PlaybackController.holdBackgroundTime(until: settled)
        },
        widgetsSay: @escaping @MainActor @Sendable (_ isPlaying: Bool) async -> Void = { isPlaying in
            await NowListeningFeed.shared.waitUntilWritten(isPlaying: isPlaying)
        }
    ) {
        self.answers = answers
        self.currentPlayer = player
        self.keepRunning = keepRunning
        self.widgetsSay = widgetsSay
    }

    private var player: PlayerObserver { currentPlayer() }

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

    /// A refusal has nowhere to be said on a widget, which goes on showing the book paused: it is logged, and iOS is
    /// told the tap failed.
    func playInPlace(bookId: String) async throws {
        do {
            let start = try await play(bookId: bookId)
            if !start.isStillStarting { await widgetsSay(true) }
        } catch {
            Log.error("A widget's Play did not start its book", error: error)
            throw error
        }
    }

    func pauseInPlace() async {
        if player.isPlaybackActive || player.isPreparing { player.togglePlayback() }
        await widgetsSay(false)
    }

    func openLibrary() { DeepLinkRouter.shared.receive(.library) }

    /// Ends once the player plays, or has failed to.
    private func untilSettled() -> Task<Void, Never> {
        let player = player
        return Task {
            for await isSettled in Observations({ player.isPlaying || player.isErrored }) where isSettled { break }
        }
    }

    /// Asks iOS for time until `settled` ends. iOS may suspend a process it started for an intent as soon as the intent
    /// answers; once audio runs, the audio background mode takes over.
    static func holdBackgroundTime(until settled: Task<Void, Never>) {
        let time = UIApplication.shared.beginBackgroundTask(withName: "start-playback") { settled.cancel() }
        guard time != .invalid else {
            settled.cancel()
            return
        }
        Task {
            await settled.value
            UIApplication.shared.endBackgroundTask(time)
        }
    }

    /// The shared starter's answer for `bookId`, as Siri tells it.
    private func started(_ answer: AssistantStart, bookId: String) -> StartedBook {
        if answer.isStillStarting { keepRunning(untilSettled()) }
        return StartedBook(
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
