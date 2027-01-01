import SwiftUI

/// Puts what a sign-out shows in a window of its own, above whatever the app has open.
///
/// The question comes the moment the server turns out to be away, while the dialog that began the sign-out may still be
/// closing. SwiftUI presents one thing at a time, and an alert attached beside that dialog can be dropped. A window
/// waits for nobody. `ErrorAlertWindow` is there for the same reason.
final class SignOutWindow {
    enum Shown: Equatable {
        /// Nothing can be changed any more that the server would never hear of.
        case wait
        case question(attempt: Int)
    }

    private var shown: Shown?
    private var window: UIWindow?
    private weak var previousKeyWindow: UIWindow?

    /// The library is gone, and the sign-out with it. UIKit would keep the window up.
    isolated deinit { close() }

    /// Shows `next` in `scene`, in place of what was there; nil takes it away.
    func show(_ next: Shown?, for signingOut: SignOutObserver, in scene: UIWindowScene?) {
        guard next != shown else { return }
        close()
        guard let next, let scene else { return }
        shown = next
        switch next {
        case .wait:
            let host = UIHostingController(rootView: SignOutWait())
            host.view.backgroundColor = .clear
            open(host, in: scene)
        case .question:
            let empty = UIViewController()
            open(empty, in: scene)
            empty.present(question(for: signingOut), animated: true)
        }
    }

    /// The buttons are the only ways out, so nothing but Cancel cancels.
    private func question(for signingOut: SignOutObserver) -> UIAlertController {
        let alert = UIAlertController(
            title: String(localized: "common.sign_out_unsent_title").titleStyled,
            message: String(localized: "common.sign_out_unsent_text"),
            preferredStyle: .alert
        )
        let goAhead = UIAlertAction(
            title: String(localized: "common.sign_out_unsent_confirm").titleStyled, style: .destructive
        ) { [weak self] _ in
            self?.close()
            signingOut.goAhead()
        }
        // The Apple TV remote's Back gives this answer too.
        let cancel = UIAlertAction(title: String(localized: "common.cancel"), style: .cancel) { [weak self] _ in
            self?.close()
            signingOut.cancel()
        }
        alert.addAction(goAhead)
        alert.addAction(cancel)
        // Where the focus starts on a television, and what Return does.
        alert.preferredAction = cancel
        return alert
    }

    private func open(_ root: UIViewController, in scene: UIWindowScene) {
        let window = UIWindow(windowScene: scene)
        // Under the error alerts' window.
        window.windowLevel = .normal + 1
        window.accessibilityViewIsModal = true
        window.rootViewController = root
        window.overrideUserInterfaceStyle = scene.keyWindow?.overrideUserInterfaceStyle ?? .unspecified
        previousKeyWindow = scene.keyWindow
        self.window = window
        window.makeKeyAndVisible()
    }

    private func close() {
        shown = nil
        guard let window else { return }
        self.window = nil
        window.isHidden = true
        previousKeyWindow?.makeKey()
    }
}

private struct SignOutWait: View {
    var body: some View {
        ProgressView()
            .accessibilityLabel(String(localized: "profiles.checking"))
    }
}

private struct SignOutHost: ViewModifier {
    let signingOut: SignOutObserver
    let isFrontWindow: Bool
    let coversPage: Bool

    @State private var window = SignOutWindow()
    @State private var scene: UIWindowScene?

    func body(content: Content) -> some View {
        content
            .background(SceneReader { scene = $0 }.accessibilityHidden(true))
            .onChange(of: shown, initial: true) { _, shown in window.show(shown, for: signingOut, in: scene) }
            .onChange(of: signingOut.isBusy) { _, isBusy in
                if isBusy, isFrontWindow { VoiceOverAnnouncement.post(String(localized: "profiles.checking")) }
            }
            // The page goes when the sign-out succeeds, and SwiftUI may hold on to its state for a while. The window
            // would lie over the sign-in page until then and take every touch.
            .onDisappear { window.show(nil, for: signingOut, in: nil) }
    }

    private var shown: SignOutWindow.Shown? {
        guard scene != nil else { return nil }
        switch signingOut.phase {
        case .idle: return nil
        case .busy: return coversPage ? .wait : nil
        case .asking: return isFrontWindow ? .question(attempt: signingOut.attempt) : nil
        }
    }
}

extension View {
    /// Asks, over whatever this window has open, whether to lose the changes that `signingOut` couldn't send. Apply
    /// once per window.
    ///
    /// - Parameters:
    ///   - isFrontWindow: With several windows, only the front one asks.
    ///   - coversPage: Whether nothing can be touched while the sign-out is at work.
    func signOutHost(_ signingOut: SignOutObserver, isFrontWindow: Bool = true, coversPage: Bool) -> some View {
        modifier(SignOutHost(signingOut: signingOut, isFrontWindow: isFrontWindow, coversPage: coversPage))
    }
}
