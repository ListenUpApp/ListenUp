import AVFoundation
import Foundation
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
        let host = ProfileHost(putAway: { order.append("put away") }, start: {})
        let screens = host.openScreens()
        let leaving = Task { await host.leave() }
        await awaitObservation { host.isSwitching }

        #expect(order.isEmpty)
        order.append("screens gone")
        screens.wentAway()
        await leaving.value

        #expect(order == ["screens gone", "put away"])
    }

    @Test func aWindowThatNeverGoesDoesNotHoldTheSwitchUp() async {
        var isPutAway = false
        let host = ProfileHost(putAway: { isPutAway = true }, start: {})
        let screens = host.openScreens()

        await host.leave()

        #expect(isPutAway)
        withExtendedLifetime(screens) {}
    }

    @Test func enteringStartsTheProfileBeforeAnyScreenReadsIt() async {
        var wasSwitchingAtStart: Bool?
        var host: ProfileHost?
        host = ProfileHost(putAway: {}, start: { wasSwitchingAtStart = host?.isSwitching })
        let follower = Follower()
        host?.add(follower)

        await host?.leave()
        host?.enter()

        #expect(wasSwitchingAtStart == true)
        #expect(host?.isSwitching == false)
        #expect(host?.generation == 1)
        #expect(follower.calls == ["leave", "enter"])
    }

    @Test func aCallerBetweenTwoProfilesWaitsForTheNextOne() async throws {
        let host = ProfileHost(putAway: {}, start: {})
        try await host.untilOpen()
        await host.leave()

        let waiting = Task { try await host.untilOpen() }
        let cancelled = Task { try await host.untilOpen() }
        cancelled.cancel()
        await #expect(throws: CancellationError.self) { try await cancelled.value }
        host.enter()
        try await waiting.value
    }

    /// What every screen's environment holds can outlive the screens, and must not keep listening to a closed profile.
    @Test func aBridgeMadeForAProfileEndsWithIt() async {
        let host = ProfileHost(putAway: {}, start: {})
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
        let host = ProfileHost(putAway: {}, start: {})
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
        #expect(cache.count == 0)
        #expect(held == nil)
    }
}
