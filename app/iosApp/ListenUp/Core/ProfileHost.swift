import Foundation
import ListenUpActivityKit
import Nuke
import Observation
import UIKit
@preconcurrency import Shared

/// Something that outlives a profile but shows one's things, CarPlay for example.
protocol ProfileFollower: AnyObject {
    /// Lets go of everything that belongs to the open profile.
    func leaveProfile()
    /// Reads everything afresh, from the profile that has just opened.
    func enterProfile()
}

/// The app's side of opening and closing a library: puts one person's screens, player and widgets away, and shows the
/// next one's.
///
/// The shared `IosProfiles` decides and closes the graph; it asks this host to leave, waits, and later asks it to enter.
/// While `isOutsideLibraries`, a graph is open only for someone signing in, and any other call to `KoinHelper` would end
/// the app.
@Observable
final class ProfileHost {
    static let shared = ProfileHost()

    /// How long the screens get to go away. A window in the background isn't redrawn, so its screens may not.
    static let screensLimit: Duration = .seconds(1)

    /// True while nobody's library is open: the app asks who is listening, or someone is signing in or being let in.
    private(set) var isOutsideLibraries: Bool
    /// Counts the profiles opened after the first: a window's screens are rebuilt when it changes.
    private(set) var generation = 0

    @ObservationIgnored private let putAway: @MainActor () async -> Void
    @ObservationIgnored private let putSignInAway: @MainActor () async -> Void
    @ObservationIgnored private let start: @MainActor () -> Void
    @ObservationIgnored private let bridge = FlowBridge()
    @ObservationIgnored private var followers: [Weak<any ProfileFollower>] = []
    @ObservationIgnored private var screens: [Weak<ProfileScreens>] = []

    init(
        isOutsideLibraries: Bool = !IosProfiles.shared.openedAtStart,
        putAway: @escaping @MainActor () async -> Void = { await ProfileHost.putProfileAway() },
        putSignInAway: @escaping @MainActor () async -> Void = { await Dependencies.shared.closeProfile() },
        start: @escaping @MainActor () -> Void = { ProfileHost.startNextProfile() }
    ) {
        self.isOutsideLibraries = isOutsideLibraries
        self.putAway = putAway
        self.putSignInAway = putSignInAway
        self.start = start
    }

    /// Does what the shared `IosProfiles` asks, for the rest of the process.
    func attach() {
        bridge.bind(IosProfiles.shared.requests) { [weak self] leaving in
            Task {
                if leaving { await self?.leave() } else { self?.enter() }
                IosProfiles.shared.requestDone()
            }
        }
    }

    /// Returns once nothing here holds the open graph's objects: a library's, or those of someone signing in.
    func leave() async {
        let wasInLibrary = !isOutsideLibraries
        isOutsideLibraries = true
        if wasInLibrary { for follower in followers { follower.value?.leaveProfile() } }
        await screensAreGone()
        if wasInLibrary { await putAway() } else { await putSignInAway() }
    }

    func enter() {
        start()
        generation += 1
        isOutsideLibraries = false
        for follower in followers { follower.value?.enterProfile() }
    }

    /// Refuses what the assistant, a widget or Control Center asked for while nobody's library is open. Waiting would not
    /// help: only the person at the device can choose whose library opens.
    func requireLibrary() throws {
        if isOutsideLibraries { throw IntentRefusal(message: String(localized: "profiles.outside_assistant")) }
    }

    /// Tells `follower` about every change of profile for as long as it lives.
    func add(_ follower: any ProfileFollower) {
        followers.removeAll { $0.value == nil || $0.value === follower }
        followers.append(Weak(follower))
    }

    func remove(_ follower: any ProfileFollower) {
        followers.removeAll { $0.value == nil || $0.value === follower }
    }

    /// What a window keeps for its screens, and tells when they are gone.
    func openScreens() -> ProfileScreens {
        let opened = ProfileScreens()
        screens.removeAll { $0.value == nil }
        screens.append(Weak(opened))
        return opened
    }

    private func screensAreGone() async {
        let deadline = ContinuousClock.now + Self.screensLimit
        while screens.contains(where: { $0.value?.areShown == true }) {
            guard ContinuousClock.now < deadline else {
                Log.warning("A profile is closing with a window's screens still there")
                return
            }
            try? await Task.sleep(for: .milliseconds(20))
        }
    }
}

/// One window's screens, from when it opens a profile until it takes them down.
///
/// The window says when they are gone. Waiting for their memory instead would never end in time: SwiftUI holds on to the
/// last screens' environment until the next ones are up.
final class ProfileScreens {
    fileprivate var areShown = true

    func wentAway() { areShown = false }
}

private struct Weak<Value> {
    private weak var object: AnyObject?
    var value: Value? { object as? Value }

    init(_ value: Value) { object = value as AnyObject }
}

// MARK: - What the app starts and stops with a profile

extension ProfileHost {
    /// Starts what runs for as long as a profile is open, windows or not. Called at launch and after each switch.
    static func startProfile() {
        // Decide who is signed in now. This runs for every launch, a CarPlay-only one with no window
        // included, and the car, the assistant's App Intents and the app's screens all read the one
        // decision it starts; asking again joins it rather than deciding a second time.
        KoinHelper.shared.getSignInDecision().start()
        // Device-local preferences (haptics, auto-rewind, Wi-Fi-only downloads) sit behind a
        // suspend read, so they arrive as a boot step or not at all: the shared StateFlows start on
        // hard-coded defaults and nothing else ever replaces them. Started here rather than awaited
        // in a view because every consumer observes those flows and re-reads on emission. A failure
        // leaves the defaults in place and must never block launch.
        Task { try? await KoinHelper.shared.initializeLocalPreferences() }
        ImageServerBase.shared.startObserving(KoinHelper.shared.getServerConfig())
        // Follow the book for the home-screen and lock-screen widgets, in launches with no window as well: a widget's
        // own button can be what started this one.
        NowListeningFeed.shared.start()
        PushListener.shared.start()
    }

    /// Launches with several people sharing the device: nobody's library is open until one of them chooses.
    static func startOutsideLibraries() {
        NowListeningFeed.shared.askForProfile()
        PushListener.shared.stop()
        UIApplication.shared.shortcutItems = []
    }

    private static func startNextProfile() {
        startProfile()
        DeepLinkRouter.shared.enterProfile()
        BackgroundDownloadHandoff.shared.attach()
    }

    /// Stops everything `startProfile` and the signed-in screens started, and forgets what it was about.
    private static func putProfileAway() async {
        NowListeningFeed.shared.stop()
        NowListeningFeed.shared.askForProfile()
        PushListener.shared.stop()
        ImageServerBase.shared.stopObserving()
        GlobalErrorObserver.deactivate()
        ErrorAlertCenter.shared.clear()
        DeepLinkRouter.shared.leaveProfile()
        PushCoordinator.shared.leaveProfile()
        QuickActionRouter.shared.forgetPending()
        CoverPersistence.shared.forgetRequests()
        UIApplication.shared.shortcutItems = []
        ImagePipeline.shared.cache.removeAll(caches: .memory)
        await Dependencies.shared.closeProfile()
    }
}

extension FlowBridge {
    /// A bridge for something every screen's environment holds: it also ends when its profile closes. UIKit can keep an
    /// environment long after its screens (a refresh control does), and the bridge would keep the closed profile with it.
    static func endingWithProfile(_ host: ProfileHost = .shared) -> FlowBridge {
        let bridge = FlowBridge()
        host.add(bridge)
        return bridge
    }
}

extension FlowBridge: ProfileFollower {
    func leaveProfile() { release() }

    /// The next profile's screens make their own.
    func enterProfile() {}
}
