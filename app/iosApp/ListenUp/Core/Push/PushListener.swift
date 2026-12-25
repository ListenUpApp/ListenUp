import Foundation
import ListenUpActivityKit
@preconcurrency import Shared

/// Tells the notification extension whose library is open, so that a push for somebody else on a shared device doesn't
/// say what it is about. The extension runs without the app, so the answer waits in the App Group for it.
final class PushListener {
    static let shared = PushListener()

    /// Read by `NotificationReader` in the extension, which can't share this file.
    static let key = "push.listenerUserId"

    private let defaults: UserDefaults?
    private let bridge = FlowBridge()

    init(defaults: UserDefaults? = UserDefaults(suiteName: WidgetSnapshotStore.appGroup)) {
        self.defaults = defaults
    }

    /// Follows who is signed in to the library that has opened.
    func start() {
        bridge.bind(KoinHelper.shared.getAuthSession().authState) { [weak self] state in
            switch state.sealedType() {
            case .authenticated(let signedIn): self?.listens(signedIn.value.userIdString)
            case .sessionLapsed(let lapsed): self?.listens(lapsed.value.userIdString)
            // Still finding out: whoever listened last is the best there is to go on.
            case .initializing, .checkingServer: break
            case .needsServerUrl, .needsSetup, .needsLogin, .pendingApproval: self?.listens(nil)
            }
        }
    }

    /// Nobody's library is open: every push is for someone who isn't listening.
    func stop() {
        bridge.cancelAll()
        listens("")
    }

    /// - Parameter userId: Empty for nobody; nil when no one is signed in, so there is no one to hide a push from.
    func listens(_ userId: String?) {
        defaults?.set(userId, forKey: Self.key)
    }
}
