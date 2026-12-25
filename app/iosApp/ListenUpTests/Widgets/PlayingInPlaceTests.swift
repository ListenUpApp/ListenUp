import Foundation
import ListenupContract
import Testing
import UIKit
import UserNotifications
@preconcurrency import Shared
@testable import ListenUp
@testable import ListenUpActivityKit

/// What the widgets' and Control Center's buttons make the player do, and what the listener is told.
@Suite("Playing in place")
struct PlayingInPlaceTests {
    /// What the controller did outside the answers it was given, in order.
    private final class Outside {
        var steps: [String] = []
        var held: [Task<Void, Never>] = []
        var isSignedOut = false
    }

    private let answers = FakeAssistantAnswers()
    private let player = PlayerObserver.detached(PlayerUiStateNothingLoaded.shared)
    private let outside = Outside()

    private var controller: ListenUp.PlaybackController {
        ListenUp.PlaybackController(
            answers: { [answers] in answers },
            player: { [player] in player },
            keepRunning: { [outside] in outside.held.append($0) },
            widgetsSay: { [outside] in outside.steps.append($0 ? "await playing" : "await paused") },
            pausePlayer: { [outside] in outside.steps.append("pause") },
            sayWhyNot: { [outside] in outside.steps.append($0.map { "say \($0)" } ?? "take back") },
            showLibrary: { [outside] in outside.steps.append("library") },
            isSignedOut: { [outside] in outside.isSignedOut }
        )
    }

    private func start(stillStarting: Bool = false, refusal: (any AppError)? = nil) -> AssistantStart {
        AssistantStart(bookId: "b1", bookTitle: "Dune", isStillStarting: stillStarting, refusal: refusal)
    }

    // MARK: - Play

    /// iOS redraws the widget the moment the intent ends, so a start waits until the snapshot says "playing".
    @Test func aStartWaitsForTheWidgetsToSayPlaying() async throws {
        try await controller.playInPlace(bookId: "b1")

        #expect(answers.requests == ["play b1"])
        #expect(outside.steps == ["take back", "await playing"])
        #expect(outside.held.isEmpty)
    }

    /// One still loading would only wait for a "playing" that is not true yet.
    @Test func aStartStillLoadingKeepsTheAppRunningInstead() async throws {
        answers.started = start(stillStarting: true)

        try await controller.playInPlace(bookId: "b1")
        #expect(outside.steps.isEmpty)

        player.replaceDetachedState(
            PlayerUiStateLoaded.fixture(phase: PlayerPhasePlaying.shared), progress: PlayerProgressRow()
        )
        await outside.held.first?.value
        #expect(outside.held.count == 1)
        #expect(outside.steps == ["take back"])
    }

    @Test func aRefusedStartIsThrownAndTheListenerIsTold() async throws {
        answers.started = start(refusal: sharedRefusal)

        await #expect(throws: IntentRefusal(message: sharedRefusal.message)) {
            try await controller.playInPlace(bookId: "held")
        }

        #expect(outside.steps == ["say \(sharedRefusal.message)"])
    }

    @Test func aStartThatFailsAfterTheIntentAnsweredIsToldToo() async throws {
        answers.started = start(stillStarting: true)
        try await controller.playInPlace(bookId: "b1")

        let error = PlaybackErrorConnectionLost(correlationId: nil, debugInfo: nil)
        player.replaceDetachedState(
            PlayerUiStateLoaded.fixture(phase: PlayerPhaseFailed(error: error), primary: PrimaryControlRetry.shared),
            progress: PlayerProgressRow()
        )
        await outside.held.first?.value

        #expect(outside.steps == ["say \(error.message)"])
    }

    /// Pause calls off a load, which then neither plays nor fails: the app must not be kept running for it.
    @Test func aStartPausedWhileItLoadsStopsKeepingTheAppRunning() async throws {
        answers.started = start(stillStarting: true)
        try await controller.playInPlace(bookId: "b1")

        player.replaceDetachedState(
            PlayerUiStateLoaded.fixture(phase: PlayerPhaseRestored.shared), progress: PlayerProgressRow()
        )
        await outside.held.first?.value

        #expect(outside.held.count == 1)
        #expect(outside.steps == ["take back"])
    }

    /// A widget iOS had not redrawn yet still offers the last listener's book.
    @Test func signedOutNothingStartsAndNothingIsSaid() async throws {
        outside.isSignedOut = true

        try await controller.playInPlace(bookId: "b1")

        #expect(answers.requests.isEmpty)
        #expect(outside.steps.isEmpty)
    }

    // MARK: - Pause

    /// Whatever this side last heard: the player observer here holds nothing, and the pause is given all the same.
    @Test func aPauseIsAlwaysGivenAndThenAwaited() async {
        await controller.pauseInPlace()
        #expect(outside.steps == ["pause", "await paused"])
    }

    // MARK: - The control

    @Test func theControlAsksForWhatItShows() {
        #expect(ListeningRequest(isOn: true, bookId: "b1") == .play(bookId: "b1"))
        #expect(ListeningRequest(isOn: false, bookId: "b1") == .pause)
        #expect(ListeningRequest(isOn: true, bookId: nil) == .openApp)
    }

    /// A Library left waiting behind the sign-in screen would move the listener there once they had signed in.
    @Test func theLibraryIsOpenedOnlyForSomeoneSignedIn() {
        controller.openLibrary()
        #expect(outside.steps == ["library"])

        outside.isSignedOut = true
        controller.openLibrary()
        #expect(outside.steps == ["library"])
    }

    @Test func theControlShowsTheBookAndWhetherItPlays() {
        let playing = NowListeningControlState(.fixture(isPlaying: true))
        #expect(playing.title == "The Long Orbit")
        #expect(playing.bookId == "b1")
        #expect(playing.isPlaying)
        #expect(playing.status(isPlaying: true) == "Playing")
        #expect(playing.status(isPlaying: false) == "Paused")
        #expect(playing.symbol(isPlaying: true) == "pause.fill")
        #expect(playing.symbol(isPlaying: false) == "play.fill")
    }

    /// iOS draws the turned-on state while the tap runs; with no book there is still nothing playing.
    @Test func theControlWithoutABookNeverSaysPlaying() {
        for state in [
            NowListeningControlState(.signedOut), NowListeningControlState(.chooseProfile),
            NowListeningControlState(.nothingPlayed),
        ] {
            #expect(state.bookId == nil)
            #expect(!state.isPlaying)
            #expect(state.status(isPlaying: true) == state.status(isPlaying: false))
            #expect(state.symbol(isPlaying: true) == "book.closed.fill")
        }
        #expect(NowListeningControlState(nil) == NowListeningControlState(.nothingPlayed))
        #expect(NowListeningControlState(.signedOut).title == "Sign in to ListenUp")
        #expect(NowListeningControlState(.chooseProfile).title == "Choose a profile")
    }

    // MARK: - The notice

    @Test func onlyAListenerWhoAllowsNotificationsIsNotified() {
        #expect(PlaybackRefusalNotice.isAllowed(.authorized))
        #expect(PlaybackRefusalNotice.isAllowed(.provisional))
        #expect(!PlaybackRefusalNotice.isAllowed(.notDetermined))
        #expect(!PlaybackRefusalNotice.isAllowed(.denied))
    }

    @Test func theNoticeSaysTheSharedErrorSilently() {
        let request = PlaybackRefusalNotice.request("The server can't be reached.")
        #expect(request.content.title == String(localized: "player.refusal_title"))
        #expect(request.content.body == "The server can't be reached.")
        #expect(request.content.sound == nil)
        #expect(request.trigger == nil)
    }

    // MARK: - Background time

    /// Hands out one task, and lets a test play iOS taking it back.
    private final class System {
        var expire: BackgroundTime.Expiry?
        var ended: [UIBackgroundTaskIdentifier] = []
        let identifier = UIBackgroundTaskIdentifier(rawValue: 7)

        var time: BackgroundTime {
            BackgroundTime(
                beginTask: { [self] expiry in
                    expire = expiry
                    return identifier
                },
                endTask: { [self] in ended.append($0) }
            )
        }
    }

    /// iOS ends an app whose time is still held when the expiration handler returns.
    @Test func expiredTimeIsGivenBackBeforeTheHandlerReturns() async {
        let system = System()
        let work = Task<Void, Never> { _ = try? await Task.sleep(for: .seconds(600)) }
        ListenUp.PlaybackController.holdBackgroundTime(until: work, using: system.time)

        system.expire?()

        #expect(system.ended == [system.identifier])
        #expect(work.isCancelled)
        await work.value
        await awaitUntil(timeout: .milliseconds(100)) { system.ended.count > 1 }
        #expect(system.ended == [system.identifier])
    }

    @Test func timeIsGivenBackWhenTheWorkIsDone() async {
        let system = System()
        ListenUp.PlaybackController.holdBackgroundTime(until: Task<Void, Never> {}, using: system.time)
        await awaitUntil { !system.ended.isEmpty }
        #expect(system.ended == [system.identifier])
    }
}
