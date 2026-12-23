import UIKit

/// One stretch of background time asked of iOS, ended exactly once: when its work is done, or inside the expiration
/// handler, since iOS ends an app that still holds time when that handler returns.
final class BackgroundTime {
    typealias Expiry = @MainActor @Sendable () -> Void

    private let beginTask: @MainActor (@escaping Expiry) -> UIBackgroundTaskIdentifier
    private let endTask: @MainActor (UIBackgroundTaskIdentifier) -> Void
    private var identifier: UIBackgroundTaskIdentifier = .invalid

    init(
        beginTask: @escaping @MainActor (@escaping Expiry) -> UIBackgroundTaskIdentifier = { expiry in
            UIApplication.shared.beginBackgroundTask(withName: "start-playback", expirationHandler: expiry)
        },
        endTask: @escaping @MainActor (UIBackgroundTaskIdentifier) -> Void = { identifier in
            UIApplication.shared.endBackgroundTask(identifier)
        }
    ) {
        self.beginTask = beginTask
        self.endTask = endTask
    }

    /// Whether iOS gave the time. `onExpiry` runs when it takes it back, just before the time is ended.
    func begin(onExpiry: @escaping Expiry) -> Bool {
        identifier = beginTask {
            onExpiry()
            self.end()
        }
        return identifier != .invalid
    }

    /// Gives the time back; after the first call, nothing.
    func end() {
        guard identifier != .invalid else { return }
        let ending = identifier
        identifier = .invalid
        endTask(ending)
    }
}
