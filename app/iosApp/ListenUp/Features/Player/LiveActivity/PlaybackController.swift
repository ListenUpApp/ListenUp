import ListenUpActivityKit
import ListenupContract
import Observation
@preconcurrency import Shared

/// The app's `PlaybackControlling` implementation — forwards playback App Intent
/// runs (Siri, Shortcuts, Control Center) to the shared player, through the app-wide `PlayerObserver`,
/// and the assistant's play, resume and sleep timer through the shared `AssistantIntents`
/// (`AssistantAnswering`), which refuse what Android's assistant refuses, in the same words.
/// Registered with `AppDependencyManager` at launch (see `ListenUpApp`).
final class PlaybackController: PlaybackControlling {

    /// The assistant's answers, resolved per call: Koin is started after the dependency is registered.
    private let answers: @MainActor @Sendable () async throws -> any AssistantAnswering
    /// True while nobody's library is open, and so there is no player to ask.
    private let isOutsideLibraries: @MainActor @Sendable () -> Bool
    private let currentPlayer: @MainActor @Sendable () -> PlayerObserver
    /// Keeps the app running until the task it is given ends.
    private let keepRunning: @MainActor @Sendable (Task<Void, Never>) -> Void
    /// Returns once the widgets' snapshot says whether a book plays, or soon after if it never does.
    private let widgetsSay: @MainActor @Sendable (_ isPlaying: Bool) async -> Void
    /// Pauses the player, never starts it.
    private let pausePlayer: @MainActor @Sendable () -> Void
    /// Tells the listener, outside the app, why a widget's Play did not start its book; nil takes that back.
    private let sayWhyNot: @MainActor @Sendable (_ message: String?) async -> Void
    private let showLibrary: @MainActor @Sendable () -> Void
    private let isSignedOut: @MainActor @Sendable () -> Bool

    init(
        answers: @escaping @MainActor @Sendable () async throws -> any AssistantAnswering = {
            try ProfileHost.shared.requireLibrary()
            return Dependencies.shared.assistantIntents
        },
        isOutsideLibraries: @escaping @MainActor @Sendable () -> Bool = { ProfileHost.shared.isOutsideLibraries },
        player: @escaping @MainActor @Sendable () -> PlayerObserver = { Dependencies.shared.playerObserver },
        keepRunning: @escaping @MainActor @Sendable (Task<Void, Never>) -> Void = { settled in
            PlaybackController.holdBackgroundTime(until: settled)
        },
        widgetsSay: @escaping @MainActor @Sendable (_ isPlaying: Bool) async -> Void = { isPlaying in
            await NowListeningFeed.shared.waitUntilWritten(isPlaying: isPlaying)
        },
        pausePlayer: @escaping @MainActor @Sendable () -> Void = { Dependencies.shared.playerObserver.pause() },
        sayWhyNot: @escaping @MainActor @Sendable (_ message: String?) async -> Void = { message in
            await PlaybackRefusalNotice.show(message)
        },
        showLibrary: @escaping @MainActor @Sendable () -> Void = { DeepLinkRouter.shared.receive(.library) },
        isSignedOut: @escaping @MainActor @Sendable () -> Bool = { NowListeningFeed.shared.isSignedOut }
    ) {
        self.answers = answers
        self.isOutsideLibraries = isOutsideLibraries
        self.currentPlayer = player
        self.keepRunning = keepRunning
        self.widgetsSay = widgetsSay
        self.pausePlayer = pausePlayer
        self.sayWhyNot = sayWhyNot
        self.showLibrary = showLibrary
        self.isSignedOut = isSignedOut
    }

    private var player: PlayerObserver { currentPlayer() }

    func togglePlayPause() { withPlayer { $0.togglePlayback() } }
    func skipForward() { withPlayer { $0.skipForward() } }
    func skipBackward() { withPlayer { $0.skipBackward() } }

    /// A command that arrives while nobody's library is open was meant for a book that has stopped, so it is dropped.
    private func withPlayer(_ command: (PlayerObserver) -> Void) {
        if !isOutsideLibraries() { command(player) }
    }

    /// The Home Screen quick action's play: started, not waited for.
    func playBook(id: String) { withPlayer { $0.play(bookId: id) } }

    /// "Play <book> in ListenUp": answered once the book plays, or still starting, through the shared starter.
    func play(bookId: String) async throws -> StartedBook {
        let answer = try await startAnswer(bookId)
        return started(answer, bookId: bookId) { self.untilSettled() }
    }

    private func startAnswer(_ bookId: String) async throws -> AssistantStart {
        let answer = try await answers().playBook(bookId: bookId)
        try refuse(answer.refusal)
        return answer
    }

    func resume() async throws -> StartedBook? {
        let answer = try await answers().resume()
        try refuse(answer.refusal)
        return answer.bookId.map { started(answer, bookId: $0) { self.untilSettled() } }
    }

    /// A widget has nowhere to say why its book did not start, so the listener is told as Android tells them: in a
    /// notification, whether the start is refused now or fails after the intent has answered.
    func playInPlace(bookId: String) async throws {
        // A widget iOS had not redrawn yet must not play the last listener's book, nor say anything about it.
        guard !isSignedOut() else { return }
        do {
            let answer = try await startAnswer(bookId)
            let start = started(answer, bookId: bookId) { self.untilSettledAndTold() }
            guard !start.isStillStarting else { return }
            await sayWhyNot(nil)
            await widgetsSay(true)
        } catch {
            Log.error("A widget's Play did not start its book", error: error)
            if let refusal = error as? IntentRefusal { await sayWhyNot(refusal.message) }
            throw error
        }
    }

    func pauseInPlace() async {
        guard !isOutsideLibraries() else { return }
        pausePlayer()
        await widgetsSay(false)
    }

    /// Signed out, the app opens on sign-in, and with nobody's library open on the list of people. Nothing may be left
    /// waiting there to happen afterwards.
    func openLibrary() {
        if !isSignedOut(), !isOutsideLibraries() { showLibrary() }
    }

    /// Ends once the start has come to something.
    private func untilSettled() -> Task<Void, Never> {
        let player = player
        return Task {
            for await isSettled in Observations({ player.hasSettledStart }) where isSettled { break }
        }
    }

    /// `untilSettled`, and until the listener has been told how it went.
    private func untilSettledAndTold() -> Task<Void, Never> {
        let player = player
        let settled = untilSettled()
        return Task {
            await withTaskCancellationHandler { await settled.value } onCancel: { settled.cancel() }
            if !Task.isCancelled { await sayWhyNot(player.sharedErrorMessage) }
        }
    }

    /// Asks iOS for time until `settled` ends. iOS may suspend a process it started for an intent as soon as the intent
    /// answers; once audio runs, the audio background mode takes over.
    static func holdBackgroundTime(until settled: Task<Void, Never>, using system: BackgroundTime = BackgroundTime()) {
        guard system.begin(onExpiry: { settled.cancel() }) else {
            settled.cancel()
            return
        }
        Task {
            await settled.value
            system.end()
        }
    }

    /// The shared starter's answer for `bookId`, as Siri tells it. A start still on its way keeps the app running for
    /// as long as `untilSettled` takes.
    private func started(
        _ answer: AssistantStart, bookId: String, untilSettled: () -> Task<Void, Never>
    ) -> StartedBook {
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
