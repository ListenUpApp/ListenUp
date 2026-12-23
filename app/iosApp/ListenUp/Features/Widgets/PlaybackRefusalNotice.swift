import Foundation
import UserNotifications

/// Says in a notification why a widget's Play did not start its book: the shared error's words under the title Android
/// uses, silently, and only for a listener who already lets ListenUp notify them. A widget never asks for that.
///
/// With the app in front it is not shown (`PushCoordinator`), because the app says it itself. A tap opens the app.
nonisolated enum PlaybackRefusalNotice {
    /// One notice at a time: the next replaces it.
    static let identifier = "playback-refused"

    /// Posts `message`, or with nil takes an earlier notice back: the book plays, so it is no longer true.
    static func show(_ message: String?) async {
        let center = UNUserNotificationCenter.current()
        guard let message else {
            center.removeDeliveredNotifications(withIdentifiers: [identifier])
            return
        }
        let settings = await center.notificationSettings()
        guard isAllowed(settings.authorizationStatus) else { return }
        do {
            try await center.add(request(message))
        } catch {
            Log.error("Could not post why a book did not start", error: error)
        }
    }

    static func isAllowed(_ status: UNAuthorizationStatus) -> Bool {
        switch status {
        case .authorized, .provisional, .ephemeral: true
        case .notDetermined, .denied: false
        @unknown default: false
        }
    }

    static func request(_ message: String) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = String(localized: "player.refusal_title")
        content.body = message
        return UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
    }
}
