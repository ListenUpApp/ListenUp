import SwiftUI

/// Someone asked to sign another device in: by scanning its code, or to type one.
struct DeviceSignInRequest: Identifiable, Equatable {
    let id = UUID()
    /// Nil to type the code.
    var link: DeviceCodeLink?
}

/// Shows the sheet for signing a device in in a window of its own, above whatever the app has open.
///
/// A scanned code can arrive while a book is being edited, and the shell can present one thing at a time: a sheet
/// attached there would close the editor and lose what was typed. `ErrorAlertWindow` is there for the same reason.
final class DeviceSignInWindow {
    private var window: UIWindow?
    private weak var previousKeyWindow: UIWindow?
    private var observer: ApproveDeviceObserver?
    private var shownID: UUID?

    /// The library the sheet was for has closed. UIKit would keep the window up.
    isolated deinit { close() }

    struct Callbacks {
        let onApproved: () -> Void
        let onClosed: () -> Void
    }

    /// Shows `request` in `scene`; nil takes the sheet away. A code scanned while the sheet is open replaces what is in
    /// it.
    func show(
        _ request: DeviceSignInRequest?, in scene: UIWindowScene?, haptics: HapticsSettings?, callbacks: Callbacks
    ) {
        guard request?.id != shownID else { return }
        guard let request, let scene else { return close() }
        shownID = request.id
        if let observer {
            if let link = request.link { observer.open(link) }
            return
        }
        let observer = ApproveDeviceObserver()
        if let link = request.link { observer.open(link) }
        self.observer = observer
        let root = DeviceSignInRoot(observer: observer, onApproved: callbacks.onApproved) { [weak self] in
            self?.close()
            callbacks.onClosed()
        }
        let host = UIHostingController(rootView: root.environment(haptics).tint(Color.listenUpOrange))
        host.view.backgroundColor = .clear
        let window = UIWindow(windowScene: scene)
        // Under the error alerts' window.
        window.windowLevel = .normal + 1
        window.accessibilityViewIsModal = true
        window.rootViewController = host
        previousKeyWindow = scene.keyWindow
        window.overrideUserInterfaceStyle = scene.keyWindow?.overrideUserInterfaceStyle ?? .unspecified
        self.window = window
        window.makeKeyAndVisible()
    }

    private func close() {
        shownID = nil
        observer = nil
        guard let window else { return }
        self.window = nil
        window.isHidden = true
        previousKeyWindow?.makeKey()
    }
}

/// An empty view with the sheet over it.
private struct DeviceSignInRoot: View {
    let observer: ApproveDeviceObserver
    let onApproved: () -> Void
    let onClosed: () -> Void

    @State private var isPresented = false

    var body: some View {
        Color.clear
            .sheet(isPresented: $isPresented, onDismiss: onClosed) {
                ApproveDeviceSheet(state: observer.state, actions: observer.actions) { isPresented = false }
            }
            .onAppear { isPresented = true }
            .onChange(of: observer.state) { _, state in
                if case .approved = state { onApproved() }
            }
    }
}

private struct DeviceSignInHost: ViewModifier {
    let shell: MainShellModel

    @State private var window = DeviceSignInWindow()
    @State private var scene: UIWindowScene?
    @Environment(HapticsSettings.self) private var haptics: HapticsSettings?

    func body(content: Content) -> some View {
        content
            .background(SceneReader { scene = $0 }.accessibilityHidden(true))
            .onChange(of: scene == nil ? nil : shell.deviceSignIn, initial: true) { _, request in
                window.show(request, in: scene, haptics: haptics, callbacks: Self.callbacks(to: shell))
            }
    }

    /// Only the shell: holding the view would hold its window, which would then never let go of itself.
    private static func callbacks(to shell: MainShellModel) -> DeviceSignInWindow.Callbacks {
        .init(
            onApproved: { [weak shell] in shell?.deviceApproved() },
            onClosed: { [weak shell] in shell?.deviceSignIn = nil }
        )
    }
}

extension View {
    /// Presents `shell`'s request to sign a device in, over whatever its window has open.
    func deviceSignInHost(_ shell: MainShellModel) -> some View {
        modifier(DeviceSignInHost(shell: shell))
    }
}

extension EnvironmentValues {
    /// Opens the sheet for typing another device's code. Provided by `MainTabView`.
    @Entry var typeDeviceCode: () -> Void = {}

    /// How many devices this window has signed in, so that the list of devices can look again. Provided by
    /// `MainTabView`.
    @Entry var approvedDevices = 0
}
