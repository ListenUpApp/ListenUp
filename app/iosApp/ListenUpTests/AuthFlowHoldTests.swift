import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// The sign-in screens can be standing in for a stored sign-in that couldn't be read. Whatever the listener does in
/// them by hand holds that one back, and only for as long as they are doing it.
@MainActor
@Suite("Sign-in by hand holds the stored one back", .serialized)
struct AuthFlowHoldTests {
    /// How many holds are running now.
    private final class Holds {
        var running = 0

        func hold() async {
            running += 1
            while !Task.isCancelled { try? await Task.sleep(for: .seconds(60)) }
            running -= 1
        }
    }

    private static func eventually(_ condition: () -> Bool) async -> Bool {
        for _ in 0..<200 where !condition() { try? await Task.sleep(for: .milliseconds(10)) }
        return condition()
    }

    private static func textField(in view: UIView) -> UITextField? {
        if let field = view as? UITextField { return field }
        return view.subviews.lazy.compactMap { textField(in: $0) }.first
    }

    @Test func typingHoldsItAndEmptyingTheFormLetsItGo() async throws {
        let holds = Holds()
        let hosted = await HostedView(AuthFlowCoordinator(openRegistration: false, holdStoredSignIn: holds.hold))
        #expect(holds.running == 0)

        let field = try #require(Self.textField(in: hosted.window))
        field.becomeFirstResponder()
        field.insertText("m")
        #expect(await Self.eventually { holds.running == 1 })

        field.deleteBackward()
        #expect(await Self.eventually { holds.running == 0 })
    }

    @Test func aScreenOpenedFromSignInHoldsIt() async {
        let holds = Holds()
        let hosted = await HostedView(AuthFlowCoordinator(openRegistration: false, holdStoredSignIn: holds.hold))

        #expect(hosted.activate(labelled: String(localized: "auth.forgot_password")))
        #expect(await Self.eventually { holds.running == 1 })
    }
}
