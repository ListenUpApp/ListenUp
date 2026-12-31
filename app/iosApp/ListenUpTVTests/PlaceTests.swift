import Testing
@testable import ListenUpTV

@Suite("Place")
struct PlaceTests {
    @Test(arguments: [
        (AuthStateKind.initializing, Place.opening),
        (.checkingServer, .opening),
        (.needsServerUrl, .server),
        (.needsSetup, .serverNotSetUp),
        (.needsLogin, .signIn),
        (.signInUnreadable, .signIn),
        (.pendingApproval, .waitingForApproval),
        (.authenticated, .library),
        (.sessionLapsed, .library)
    ])
    func eachSignInStateHasItsPage(state: AuthStateKind, place: Place) {
        #expect(Place(state, isWelcoming: false) == place)
    }

    @Test func theLibraryWaitsForTheGreeting() {
        #expect(Place(.authenticated, isWelcoming: true) == .signIn)
    }

    /// Changing server while a code is on screen has to leave the code.
    @Test func theGreetingHoldsBackNothingButTheLibrary() {
        #expect(Place(.needsServerUrl, isWelcoming: true) == .server)
    }

    /// Somebody stuck on the way into their library mustn't keep the others out of theirs.
    @Test(arguments: [Place.opening, .server, .serverNotSetUp, .signIn, .waitingForApproval, .library])
    func everyPageOfASharedTelevisionClosesOnLeaving(place: Place) {
        #expect(place.closesOnLeaving(isShared: true))
        #expect(place.closesOnLeaving(isShared: false) == (place == .library))
    }
}
