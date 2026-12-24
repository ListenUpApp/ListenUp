import SwiftUI

/// Puts the error alert in a window of its own, above whatever the app has open.
///
/// SwiftUI presents an alert from the view it is attached to, and the shell can present one thing at a time: an alert
/// attached there closes the sheet, cover or player that is open. A window above them leaves them as they are, wherever
/// in the app they came from, and outlives one that is being swiped away.
final class ErrorAlertWindow {
    private var window: UIWindow?
    private weak var previousKeyWindow: UIWindow?
    private var shownID: UUID?

    /// The screens that showed the alert are gone, with whoever it was meant for. UIKit would keep the window up.
    isolated deinit { close() }

    /// Shows `alert` in `scene`, in place of one already there; nil takes it away. `onDismiss` is called once the
    /// reader has closed it, not when it is taken away.
    func show(_ alert: ErrorAlert?, in scene: UIWindowScene?, onDismiss: @escaping () -> Void) {
        guard alert?.id != shownID else { return }
        close()
        guard let alert, let scene else { return }
        shownID = alert.id
        let controller = UIAlertController(title: alert.title, message: alert.message, preferredStyle: .alert)
        // Informational: nothing to choose, so OK is the right title (HIG, Alerts).
        controller.addAction(UIAlertAction(title: String(localized: "common.ok"), style: .cancel) { [weak self] _ in
            self?.close()
            onDismiss()
        })
        let window = UIWindow(windowScene: scene)
        window.windowLevel = .alert
        // VoiceOver stays with the alert, as it does with one presented the usual way.
        window.accessibilityViewIsModal = true
        window.rootViewController = UIViewController()
        previousKeyWindow = scene.keyWindow
        self.window = window
        window.makeKeyAndVisible()
        window.rootViewController?.present(controller, animated: true)
    }

    private func close() {
        shownID = nil
        guard let window else { return }
        self.window = nil
        window.isHidden = true
        previousKeyWindow?.makeKey()
    }
}
