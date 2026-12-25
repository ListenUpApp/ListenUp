import AVFoundation
import Foundation
import ListenUpActivityKit
import MediaPlayer
import Testing
@testable import ListenUp

/// A change of profile closes everything one person's screens and player read from. What is still there when the graph
/// closes would read a closed database, or show one person's books to the next.
@Suite("Profile host")
struct ProfileHostTests {
    private final class Follower: ProfileFollower {
        var calls: [String] = []
        func leaveProfile() { calls.append("leave") }
        func enterProfile() { calls.append("enter") }
    }

    @Test func leavingWaitsForTheScreensBeforePuttingTheProfileAway() async {
        var order: [String] = []
        let host = ProfileHost(isOutsideLibraries: false, putAway: { order.append("put away") }, start: {})
        let screens = host.openScreens()
        let leaving = Task { await host.leave() }
        await awaitObservation { host.isOutsideLibraries }

        #expect(order.isEmpty)
        order.append("screens gone")
        screens.wentAway()
        await leaving.value

        #expect(order == ["screens gone", "put away"])
    }

    @Test func aWindowThatNeverGoesDoesNotHoldTheSwitchUp() async {
        var isPutAway = false
        let host = ProfileHost(isOutsideLibraries: false, putAway: { isPutAway = true }, start: {})
        let screens = host.openScreens()

        await host.leave()

        #expect(isPutAway)
        withExtendedLifetime(screens) {}
    }

    @Test func enteringStartsTheProfileBeforeAnyScreenReadsIt() async {
        var wasOutsideAtStart: Bool?
        var host: ProfileHost?
        host = ProfileHost(isOutsideLibraries: false, putAway: {}, start: { wasOutsideAtStart = host?.isOutsideLibraries })
        let follower = Follower()
        host?.add(follower)

        await host?.leave()
        host?.enter()

        #expect(wasOutsideAtStart == true)
        #expect(host?.isOutsideLibraries == false)
        #expect(host?.generation == 1)
        #expect(follower.calls == ["leave", "enter"])
    }

    /// Someone who signed in to join gets their library, or drops out: only what their sign-in used goes, and what
    /// follows a library has none to let go of.
    @Test func leavingASignInPutsNoLibraryAway() async {
        var order: [String] = []
        let host = ProfileHost(
            isOutsideLibraries: true, putAway: { order.append("library") },
            putSignInAway: { order.append("sign-in") }, start: {}
        )
        let follower = Follower()
        host.add(follower)
        let screens = host.openScreens()

        let leaving = Task { await host.leave() }
        await Task.yield()
        #expect(order.isEmpty)
        screens.wentAway()
        await leaving.value

        #expect(order == ["sign-in"])
        #expect(follower.calls.isEmpty)
        #expect(host.isOutsideLibraries)
    }

    /// Only the person at the device can choose whose library opens, so a widget or Siri is told so at once.
    @Test func nothingFromOutsideTheAppRunsWithNoLibraryOpen() async throws {
        let host = ProfileHost(isOutsideLibraries: false, putAway: {}, start: {})
        try host.requireLibrary()

        await host.leave()

        #expect(throws: IntentRefusal.self) { try host.requireLibrary() }
    }

    /// What every screen's environment holds can outlive the screens, and must not keep listening to a closed profile.
    @Test func aBridgeMadeForAProfileEndsWithIt() async {
        let host = ProfileHost(isOutsideLibraries: false, putAway: {}, start: {})
        var ended: [String] = []
        let profiles = FlowBridge.endingWithProfile(host)
        profiles.onRelease { ended.append("profile's") }
        let apps = FlowBridge()
        apps.onRelease { ended.append("app's") }

        await host.leave()

        #expect(ended == ["profile's"])
        withExtendedLifetime((profiles, apps)) {}
    }

    @Test func theHostDoesNotKeepAFollowerAlive() async {
        let host = ProfileHost(isOutsideLibraries: false, putAway: {}, start: {})
        weak var gone: Follower?
        do {
            let follower = Follower()
            gone = follower
            host.add(follower)
        }
        #expect(gone == nil)
        await host.leave()
    }
}

@Suite("Closing a profile's player")
struct ProfilePlayerCloseTests {
    @Test func closingSavesThePlaceAndEndsTheEngine() async {
        let harness = PlayerHarness()
        await harness.loadAndStart("book1")
        await awaitObservation { harness.coordinator.isPlaying }

        await harness.coordinator.close()

        #expect(harness.coordinator.engineBook == nil)
        #expect(await harness.engine.didRelease)
        #expect(harness.progress.savedNow.contains { $0.0 == "book1" })
    }

    @Test func closingTakesTheBookOffTheLockScreen() async {
        let session = MPNowPlayingSession(players: [AVPlayer()])
        let harness = PlayerHarness(system: SystemIntegration(session: session))
        await harness.loadAndStart("book1")
        await awaitObservation { harness.coordinator.isPlaying }
        #expect(session.nowPlayingInfoCenter.nowPlayingInfo != nil)

        await harness.coordinator.close()

        #expect(session.nowPlayingInfoCenter.nowPlayingInfo == nil)
    }

    @Test func aCacheForgetsWhatItHeld() {
        final class Held {}
        let cache = LockedCache()
        weak var held: Held?
        do { held = cache.resolve(key: "held") { Held() } }
        #expect(held != nil)
        cache.removeAll()
        #expect(held == nil)
    }
}
