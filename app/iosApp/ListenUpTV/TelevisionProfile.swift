import Foundation
import Nuke
import UIKit
@preconcurrency import Shared

/// What the Apple TV app starts and stops with a profile.
extension ProfileHost {
    /// Starts what runs for as long as a profile is open. Called at launch and after each switch.
    static func startProfile() {
        KoinHelper.shared.getSignInDecision().start()
        ImageServerBase.shared.startObserving(KoinHelper.shared.getServerConfig())
        Task { try? await KoinHelper.shared.initializeLocalPreferences() }
    }

    static func startNextProfile() { startProfile() }

    static func putProfileAway() async {
        await TelevisionPlayer.close()
        ScreenRest.shared.covers = []
        GlobalErrorObserver.deactivate()
        ErrorAlertCenter.shared.clear()
        ImageServerBase.shared.stopObserving()
        ImagePipeline.shared.cache.removeAll(caches: .memory)
    }

    /// Everything signing in used goes with its screens.
    static func putSignInAway() async {}
}

/// Closes the open library as its person leaves the app, so that nobody finds it open: it next opens on
/// "Who's Listening?".
enum LeavingTheApp {
    /// How long closing may take before tvOS stops the app for overstaying.
    private static let limit: Duration = .seconds(5)

    static func closeLibrary() {
        stayAwake {
            IosProfiles.shared.screens.switchProfile()
            let deadline = ContinuousClock.now + limit
            while ContinuousClock.now < deadline, DeviceScreenValue(IosProfiles.shared.screens.screen.value).step != 1 {
                try? await Task.sleep(for: .milliseconds(50))
            }
        }
    }

    /// A book that plays goes on without the app on the screen.
    static func savePlace() { stayAwake { await TelevisionPlayer.savePosition() } }

    private static func stayAwake(_ work: @escaping () async -> Void) {
        var stay = UIBackgroundTaskIdentifier.invalid
        let end = {
            guard stay != .invalid else { return }
            UIApplication.shared.endBackgroundTask(stay)
            stay = .invalid
        }
        stay = UIApplication.shared.beginBackgroundTask(expirationHandler: end)
        Task {
            await work()
            end()
        }
    }
}
