import Testing
@preconcurrency import Shared
@testable import ListenUp

@Suite("AuthStateKind")
struct AuthStateKindTests {
    // AuthStateObserver itself needs a live KMP AuthSession; its construction is
    // reviewed against the contract. AuthStateKind — the flattened enum the UI
    // switches on — is pure and verified here.
    @Test func allNineCasesAreDistinct() {
        let all: [AuthStateKind] = [
            .initializing, .needsServerUrl, .checkingServer,
            .needsSetup, .needsLogin, .signInUnreadable, .pendingApproval, .authenticated, .sessionLapsed
        ]
        #expect(Set(all).count == 9)
    }

    /// Taken for a sign-out, a Keychain that can't be read yet walled the car and emptied the icon's recent books.
    @Test func aSignInScreenStandingInForAnUnreadableSignInIsNotASignOut() {
        let standingIn = AuthStateKind(AuthStateNeedsLogin(openRegistration: true, storedSignInUnreadable: true))
        let signedOut = AuthStateKind(AuthStateNeedsLogin(openRegistration: true, storedSignInUnreadable: false))

        #expect(standingIn == .signInUnreadable)
        #expect(!standingIn.isSignedOut)
        #expect(signedOut == .needsLogin)
        #expect(signedOut.isSignedOut)
    }

    @Test func equatableHoldsForMatchingCases() {
        #expect(AuthStateKind.authenticated == AuthStateKind.authenticated)
        #expect(AuthStateKind.needsLogin != AuthStateKind.needsSetup)
    }
}
