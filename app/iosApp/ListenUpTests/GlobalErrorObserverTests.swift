import Foundation
import ListenupContract
import Shared
import Testing
@testable import ListenUp

/// What the app-level error alert says. A server fault names its reference so a screenshot leads to the server's
/// log line; every other error, the app's own faults included, says exactly its own words.
@Suite("GlobalErrorObserver")
struct GlobalErrorObserverTests {
    @Test func aServerFaultNamesTheHeadOfItsCorrelationId() {
        let text = GlobalErrorObserver.alertText(
            code: "INTERNAL_ERROR",
            message: "Something went wrong on the server.",
            correlationId: "1a2b3c4d-5e6f-7a8b"
        )
        #expect(text == "Something went wrong on the server. Reference 1a2b3c4d.")
    }

    @Test func aServerFaultWithoutACorrelationIdSaysItsOwnWords() {
        let text = GlobalErrorObserver.alertText(
            code: "INTERNAL_ERROR",
            message: "Something went wrong on the server.",
            correlationId: nil
        )
        #expect(text == "Something went wrong on the server.")
    }

    @Test func anAppSideFaultSaysItHappenedInTheApp() {
        let text = GlobalErrorObserver.alertText(
            code: "CLIENT_UNEXPECTED",
            message: "Something went wrong in the app.",
            correlationId: nil
        )
        #expect(text == "Something went wrong in the app.")
    }

    /// These screens close as they save, so the alert is the only place that can say what wasn't kept. The save went
    /// through: the alert says so, and nothing says that something went wrong.
    @Test func aSaveThatLeftSomethingOutIsNotCalledAFailure() async throws {
        let saved: [any AppError] = [
            TransportErrorChapterTitlesNotKept(correlationId: nil, debugInfo: nil),
            TransportErrorPhotoPositionNotKept(correlationId: nil, debugInfo: nil),
            TransportErrorImageNotUploaded(correlationId: nil, debugInfo: nil),
            TransportErrorImageUploadQueued(correlationId: nil, debugInfo: nil)
        ]
        for error in saved {
            let alert = try await alert(for: error)
            #expect(alert.title == error.message)
            #expect(alert.message == nil)
        }
    }

    @Test func somethingTheServerIsTooOldForIsNotCalledAFault() async throws {
        let error = TransportErrorServerTooOld(correlationId: nil, debugInfo: nil)
        let alert = try await alert(for: error)
        #expect(alert.title == "This needs a newer ListenUp server.")
        #expect(alert.message == nil)
    }

    @Test func aServerThatWasNeverReachedIsNotCalledAFault() async throws {
        let error = TransportErrorServerNeverReached(correlationId: nil, debugInfo: nil)
        let alert = try await alert(for: error)
        #expect(alert.title == "Connect to your server to change this.")
        #expect(alert.message == nil)
    }

    @Test func aFailureKeepsItsTitle() async throws {
        let error = TransportErrorNetworkUnavailable(correlationId: nil, debugInfo: nil)
        let alert = try await alert(for: error)
        #expect(alert.title == String(localized: "common.something_went_wrong"))
        #expect(alert.message == error.message)
    }

    /// What the reader is shown when `error` is put on the shared bus.
    private func alert(for error: any AppError) async throws -> ErrorAlert {
        let center = ErrorAlertCenter()
        let bus = ErrorBus()
        let observer = GlobalErrorObserver(center: center, errorBus: bus)
        defer { withExtendedLifetime(observer) {} }
        for _ in 0..<100 where center.current == nil {
            // Again each time: the bus keeps nothing for an observer that is still subscribing.
            bus.emit(error: error)
            try await Task.sleep(for: .milliseconds(20))
        }
        return try #require(center.current)
    }
}
