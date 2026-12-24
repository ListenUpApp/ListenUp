import UIKit
import UserNotifications
@preconcurrency import Shared

/// Owns the iOS push lifecycle: notification authorization, APNs registration, foreground
/// suppression, and tap-through.
///
/// Activation is deliberately post-auth (`RootView` calls `activate()` when auth turns
/// `.authenticated`, mirroring Android's once-per-session `AppShell` prompt): a user who has
/// never signed in has no reason to grant notifications. The APNs token itself arrives via
/// `AppDelegate.didRegisterForRemoteNotificationsWithDeviceToken`, which hands it to the shared
/// `PushRegistrar`; this type never sees the token.
///
/// Rendering needs no code here: the relay sends `alert` pushes whose `aps` envelope names the
/// bundle's generic loc-keys (`push.generic_title` / `push.generic_body`), so iOS renders them
/// natively with the app closed. Per-type enriched text and action buttons arrive with the
/// notification service extension (spec 2026-08-11 §1.2), alongside the first payload that
/// needs them.
final class PushCoordinator: NSObject {
    static let shared = PushCoordinator()

    /// Where shade taps land — one router for the process, as this coordinator is one per process.
    /// Owned here rather than by a window's `RootView`: with several iPad windows, each window used
    /// to overwrite this with its own router, so a tap landed in whichever window happened to wire
    /// it last (possibly one since closed). Every window's shell now observes this one router and
    /// claims taps through it (`PushTapRouter.claimPending(for:)`). Built before `activate()` can
    /// assign the delegate, so `didReceive` never meets a missing router.
    let tapRouter = PushTapRouter()

    private var delegateInstalled = false
    private var activation = PushActivation()

    /// Brings push up for the current session. Call on every transition to `.authenticated`.
    ///
    /// Per process (once): the notification delegate, the permission prompt, APNs registration.
    /// Per session (every call): the idempotent server-side registration sync, so a second sign-in
    /// in the same process does not leave the new session without a push token. `PushActivation`
    /// decides which; this method performs the steps.
    func activate() {
        if !delegateInstalled {
            delegateInstalled = true
            UNUserNotificationCenter.current().delegate = self
        }
        Task {
            let settings = await UNUserNotificationCenter.current().notificationSettings()
            let authorization: PushAuthorization =
                switch settings.authorizationStatus {
                case .notDetermined: .notDetermined
                case .denied: .denied
                default: .granted
                }
            await perform(activation.steps(for: authorization))
        }
    }

    /// Drops a tap meant for the profile being closed, and registers again for the next one.
    func leaveProfile() {
        tapRouter.forgetPending()
        activation.forgetRegistration()
    }

    private func perform(_ steps: [PushActivationStep]) async {
        for step in steps {
            switch step {
            case .requestAuthorization:
                let center = UNUserNotificationCenter.current()
                let granted = (try? await center.requestAuthorization(options: [.alert, .sound, .badge])) ?? false
                guard granted else {
                    Log.info("Notification authorization denied — staying SSE-only")
                    return
                }
                await perform(activation.steps(for: .granted))
            case .registerWithAPNs:
                UIApplication.shared.registerForRemoteNotifications()
            case .syncRegistration:
                // Idempotent server-side sync: covers the token that arrived on an earlier run
                // and the fresh one (the AppDelegate callback's own registration).
                do {
                    try await KoinHelper.shared.syncPushRegistration()
                } catch {
                    Log.error("Push registration sync failed", error: error)
                }
            }
        }
    }
}

extension PushCoordinator: UNUserNotificationCenterDelegate {
    /// Foreground suppression (Android parity): while the app is visible the running UI is the
    /// better surface, so the system banner stays hidden — EXCEPT for a test notification, whose
    /// whole purpose is to prove a banner can reach this device, and which is triggered from
    /// Settings and therefore always arrives foregrounded. See `PushForegroundPolicy`.
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        let userInfo = notification.request.content.userInfo
        return PushForegroundPolicy.presentsInForeground(userInfo: userInfo) ? [.banner, .sound] : []
    }

    /// Tap-through: the default body tap hands the payload to `PushTapRouter`, which decodes it
    /// through the Kotlin `PushTapRouting` seam and holds the outcome until the tab shell
    /// consumes it. Dismiss and action taps stay untouched (body-tap-only scope, spec §3).
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse
    ) async {
        guard response.actionIdentifier == UNNotificationDefaultActionIdentifier else { return }
        let payload = response.notification.request.content.userInfo["payload"] as? String
        await MainActor.run { tapRouter.handleTap(payloadJson: payload) }
    }
}
