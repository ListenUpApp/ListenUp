import AVFoundation
import Foundation
import Testing
@testable import ListenUp

/// AVFoundation and AVAudioSession report the real reason for a failure beneath a generic top error
/// (`AVFoundationErrorDomain -11800` is "unknown"), and spell their status codes as four characters. A log line
/// that keeps only the top domain and code cannot tell one cause from another.
@Suite("Error causes")
struct ErrorCausesTests {
    private func error(_ domain: String, _ code: Int, causedBy causes: NSError...) -> NSError {
        switch causes.count {
        case 0: NSError(domain: domain, code: code)
        case 1: NSError(domain: domain, code: code, userInfo: [NSUnderlyingErrorKey: causes[0]])
        default: NSError(domain: domain, code: code, userInfo: [NSMultipleUnderlyingErrorsKey: causes])
        }
    }

    @Test func theChainNamesEachUnderlyingErrorBeneathTheTopOne() {
        let failure = error(
            AVFoundationErrorDomain, -11800,
            causedBy: error(NSOSStatusErrorDomain, -12860, causedBy: error(NSPOSIXErrorDomain, 5))
        )

        #expect(
            ErrorCauses.chain(of: failure) ==
                "AVFoundationErrorDomain -11800 ← NSOSStatusErrorDomain -12860 ← NSPOSIXErrorDomain 5"
        )
    }

    @Test func aStatusCodeThatSpellsFourCharactersIsShownAsThem() {
        let expired = error(NSOSStatusErrorDomain, 561_210_739)

        #expect(ErrorCauses.chain(of: expired) == "NSOSStatusErrorDomain 561210739 '!ses'")
    }

    @Test func aCodeThatIsNotFourPrintableCharactersIsShownAsANumberOnly() {
        #expect(ErrorCauses.chain(of: error(AVFoundationErrorDomain, -11819)) == "AVFoundationErrorDomain -11819")
        #expect(ErrorCauses.chain(of: error(NSPOSIXErrorDomain, 2)) == "NSPOSIXErrorDomain 2")
    }

    @Test func severalUnderlyingErrorsAreAllNamed() {
        let failure = error(
            AVFoundationErrorDomain, -11800,
            causedBy: error(NSOSStatusErrorDomain, -12860), error(NSURLErrorDomain, -1005)
        )

        #expect(
            ErrorCauses.chain(of: failure) ==
                "AVFoundationErrorDomain -11800 ← NSOSStatusErrorDomain -12860 ← NSURLErrorDomain -1005"
        )
    }

    @Test func anEndlessChainStopsAtTheDepthLimit() {
        var failure = error(NSPOSIXErrorDomain, 0)
        for depth in 1...20 { failure = error(NSPOSIXErrorDomain, depth, causedBy: failure) }

        #expect(ErrorCauses.chain(of: failure).components(separatedBy: " ← ").count == ErrorCauses.maxDepth)
    }

    @Test func thereIsNothingToAddWhenTheErrorHasNoCauseAndAPlainCode() {
        struct Plain: Error {}

        #expect(ErrorCauses.detail(of: Plain()) == nil)
        #expect(ErrorCauses.detail(of: error(AVFoundationErrorDomain, -11800)) == nil)
    }

    @Test func thereIsSomethingToAddForAnUnderlyingErrorOrAFourCharacterCode() {
        let wrapped = error(AVFoundationErrorDomain, -11800, causedBy: error(NSOSStatusErrorDomain, -12860))
        #expect(ErrorCauses.detail(of: wrapped) == "AVFoundationErrorDomain -11800 ← NSOSStatusErrorDomain -12860")
        let expired = error(NSOSStatusErrorDomain, 561_210_739)
        #expect(ErrorCauses.detail(of: expired) == "NSOSStatusErrorDomain 561210739 '!ses'")
    }

    @Test func aLogFileLineCarriesTheCausesBetweenTheErrorAndTheDetail() {
        let failure = error(NSOSStatusErrorDomain, 561_210_739)

        let line = Log.fileLine("Failed to configure audio session", detail: "book-42", error: failure)

        #expect(line.contains("[NSOSStatusErrorDomain 561210739 '!ses']"))
        #expect(line.hasSuffix(" — book-42"))
    }

    @Test func aPlaybackItemFailureKeepsItsCausesForTheLog() {
        let failure = PlaybackItemFailure(
            error(AVFoundationErrorDomain, -11800, causedBy: error(NSOSStatusErrorDomain, -12860))
        )

        #expect(failure.detail == "AVFoundationErrorDomain -11800")
        #expect(failure.causes == "AVFoundationErrorDomain -11800 ← NSOSStatusErrorDomain -12860")
    }
}

/// iOS posts "lost" when its media services stop and "reset" when they are back; both must reach the player, so a
/// stretch in which nothing can play is visible in the log.
@Suite("Media-services notifications")
struct MediaServicesNotificationTests {
    @Test func theLostNotificationIsReadAsLost() {
        let event = AudioSessionEvent(Notification(name: AVAudioSession.mediaServicesWereLostNotification))

        guard case .mediaServicesLost = event else {
            Issue.record("expected .mediaServicesLost, got \(String(describing: event))")
            return
        }
    }

    @Test func theResetNotificationIsStillReadAsReset() {
        let event = AudioSessionEvent(Notification(name: AVAudioSession.mediaServicesWereResetNotification))

        guard case .mediaServicesReset = event else {
            Issue.record("expected .mediaServicesReset, got \(String(describing: event))")
            return
        }
    }

    @Test func bothAreAmongTheObservedNames() {
        #expect(AudioSessionEvent.observedNames.contains(AVAudioSession.mediaServicesWereLostNotification))
        #expect(AudioSessionEvent.observedNames.contains(AVAudioSession.mediaServicesWereResetNotification))
    }
}
