import Foundation
import ListenUpActivityKit
import Nuke
import UIKit
@preconcurrency import Shared

/// What the iPhone and iPad app starts and stops with a profile.
extension ProfileHost {
    /// Refuses what the assistant, a widget or Control Center asked for while nobody's library is open. Waiting would not
    /// help: only the person at the device can choose whose library opens.
    func requireLibrary() throws {
        if isOutsideLibraries { throw IntentRefusal(message: String(localized: "profiles.outside_assistant")) }
    }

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

    static func startNextProfile() {
        startProfile()
        DeepLinkRouter.shared.enterProfile()
        BackgroundDownloadHandoff.shared.attach()
    }

    /// Stops everything `startProfile` and the signed-in screens started, and forgets what it was about.
    static func putProfileAway() async {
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

    /// Forgets what signing in used, which closes or becomes a library.
    static func putSignInAway() async {
        await Dependencies.shared.closeProfile()
    }
}
