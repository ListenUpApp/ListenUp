import Foundation
import Shared
import Testing
@testable import ListenUp

/// The history screen's state: its phases, the open sitting, and the question before a jump that loses a place.
@Suite("Listening history observer")
struct ListeningHistoryObserverTests {
    private let commands = RecordedHistoryCommands()

    @Test func itStartsLoadingAndFollowsTheState() {
        let observer = commands.observer()
        #expect(isLoading(observer.phase))
        observer.apply(ListeningHistoryUiStateEmpty.shared)
        if case .empty = observer.phase {} else { Issue.record("not empty") }
        observer.apply(ListeningHistoryUiStateError.shared)
        if case .error = observer.phase {} else { Issue.record("not an error") }
        observer.apply(HistoryFixture.ready())
        if case .ready(let content) = observer.phase {
            #expect(content.months.count == 2)
        } else {
            Issue.record("not ready")
        }
        observer.apply(ListeningHistoryUiStateLoading.shared)
        #expect(isLoading(observer.phase))
    }

    @Test func retryIsPassedOn() {
        commands.observer().retry()
        #expect(commands.retryCount == 1)
    }

    // MARK: - The open sitting

    @Test func aSittingOpensWhenTheSharedStateHasIt() {
        let observer = commands.observer()
        observer.apply(HistoryFixture.ready())
        observer.open("s1")
        #expect(commands.opened == ["s1"])
        #expect(!observer.isDetailOpen)
        observer.apply(HistoryFixture.ready(opened: HistoryFixture.detail()))
        #expect(observer.isDetailOpen)
        #expect(observer.detail?.sitting.id == "s1")
    }

    /// The sheet keeps its content while it slides away, and a state sent before the close doesn't reopen it.
    @Test func closingIsImmediateAndStays() {
        let observer = commands.observer()
        observer.open("s1")
        observer.apply(HistoryFixture.ready(opened: HistoryFixture.detail()))
        observer.close()
        #expect(!observer.isDetailOpen)
        #expect(observer.detail != nil)
        #expect(commands.closeCount == 1)
        observer.apply(HistoryFixture.ready(opened: HistoryFixture.detail()))
        #expect(!observer.isDetailOpen)
    }

    // MARK: - The question

    @Test func playingAsksFirstAndAJumpAsksNothing() {
        let observer = commands.observer()
        let spot = HistorySpot(from: HistoryFixture.place(14, 31_000))
        observer.play(from: spot)
        #expect(commands.plays == [.init(spot: spot, asksFirst: true)])
        #expect(observer.question == nil)
    }

    @Test func aPlaceAboutToBeLostRaisesTheQuestion() {
        let observer = commands.observer()
        observer.apply(wouldLosePlace)
        #expect(observer.question?.title == "Go back to Ch\u{00A0}14 · 0:31?")
        #expect(observer.question?.message == "You're at Ch\u{00A0}15 · 12:40 now.")
        #expect(commands.plays.isEmpty)
    }

    @Test func goBackPlaysWithoutAskingAgain() throws {
        let observer = commands.observer()
        observer.apply(wouldLosePlace)
        let question = try #require(observer.question)
        observer.goBack(question)
        #expect(observer.question == nil)
        #expect(commands.plays == [.init(spot: question.spot, asksFirst: false)])
    }

    @Test func cancelMovesNothing() {
        let observer = commands.observer()
        observer.apply(wouldLosePlace)
        observer.dismissQuestion()
        #expect(observer.question == nil)
        #expect(commands.plays.isEmpty)
    }

    private var wouldLosePlace: ListeningHistoryEventWouldLosePlace {
        ListeningHistoryEventWouldLosePlace(
            place: HistoryFixture.place(14, 31_000), lost: HistoryFixture.place(15, 760_000)
        )
    }

    private func isLoading(_ phase: HistoryPhase) -> Bool {
        if case .loading = phase { true } else { false }
    }
}
