import Foundation

/// Whether the person a push is for is the one listening on this device now. On a shared device a push for somebody else
/// says only that there is something new.
enum NotificationReader {
    /// `PushListener` in the app writes this; the two targets share no code.
    private static let appGroup = "group.com.calypsan.listenup.client"
    private static let key = "push.listenerUserId"

    /// True unless the push names its person and the app has said that somebody else, or nobody, is listening.
    static func isListening(
        userInfo: [AnyHashable: Any],
        listener: String? = UserDefaults(suiteName: appGroup)?.string(forKey: key)
    ) -> Bool {
        guard let listener,
              let raw = userInfo["payload"] as? String,
              let object = try? JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: Any],
              let recipient = object["recipientUserId"] as? String
        else { return true }
        return recipient == listener
    }
}
