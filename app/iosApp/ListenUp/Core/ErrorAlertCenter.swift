import Foundation
import SwiftUI

/// One failure the app is telling the user about, as a native value.
///
/// Not a bridged Kotlin type: this reaches a SwiftUI view body, and a bridged object re-bridges
/// every property read on every diff. The `id` is per presentation, not per sentence, so the same
/// failure happening again later is a new alert rather than the one already dismissed.
struct ErrorAlert: Identifiable, Equatable, Sendable {
    let id: UUID
    let title: String
    /// An `AppError.message`: user-facing-quality and period-terminated by contract, so it is shown
    /// verbatim. Nil when the title says it all.
    let message: String?

    init(id: UUID = UUID(), title: String = String(localized: "common.something_went_wrong"), message: String?) {
        self.id = id
        self.title = title
        self.message = message
    }

    func saysTheSame(as other: ErrorAlert) -> Bool {
        title == other.title && message == other.message
    }
}

/// Holds the error alert on screen, and the ones waiting behind it.
///
/// One per process (`shared`). `GlobalErrorObserver` posts every `AppError` from the shared
/// bus here, and `errorAlertHost(_:)` presents them as a system alert — the iOS way (iosApp rule 10)
/// rather than the Compose snackbar this replaced, which auto-dismissed after four seconds and was
/// never announced to VoiceOver. A failure on the bus is a task the user started that didn't
/// happen; nothing else on screen says so, so it earns the interruption. HIG, Feedback ("Show people
/// when a command can't be carried out") and Alerts.
///
/// **Why a queue.** An alert is modal and shows one at a time. Two failures in a row must not become
/// one: the second waits until the first is dismissed. The same sentence already showing or waiting
/// is not queued again (a retry that fails identically is one alert). The queue is bounded: past
/// `maxQueued` the oldest *waiting* alert is dropped, because the newest is what the user just did.
///
/// **Why dismissing and showing the next are two steps.** Swapping the next alert in during the
/// first one's dismissal would read as one alert changing its words. So `dismissCurrent()` clears the
/// slot, and the host calls `showNext()` once the first alert has gone.
@Observable
final class ErrorAlertCenter {
    /// Past this, the oldest waiting alert is dropped. Four is already more than anyone reads.
    static let maxQueued = 4

    private(set) var current: ErrorAlert?
    private var queue: [ErrorAlert] = []

    static let shared = ErrorAlertCenter()

    init() {}

    /// Whether an alert is waiting behind the one showing (or behind an empty slot mid-dismissal).
    var hasWaiting: Bool { !queue.isEmpty }

    /// Show `message`, or queue it behind the alert already showing.
    func post(_ message: String) { post(ErrorAlert(message: message)) }

    func post(_ alert: ErrorAlert) {
        if current?.saysTheSame(as: alert) == true || queue.contains(where: alert.saysTheSame) { return }
        guard current == nil, queue.isEmpty else {
            queue.append(alert)
            if queue.count > Self.maxQueued { queue.removeFirst() }
            return
        }
        current = alert
    }

    /// The alert showing was dismissed.
    func dismissCurrent() {
        current = nil
    }

    func clear() {
        current = nil
        queue = []
    }

    /// Present the next waiting alert, if the slot is free.
    func showNext() {
        guard current == nil, !queue.isEmpty else { return }
        current = queue.removeFirst()
    }
}

private struct ErrorAlertHost: ViewModifier {
    let center: ErrorAlertCenter
    /// With several windows, only the front one presents the shared alert.
    let isFrontWindow: Bool

    @State private var alertWindow = ErrorAlertWindow()
    @State private var scene: UIWindowScene?

    func body(content: Content) -> some View {
        content
            .background(SceneReader { scene = $0 }.accessibilityHidden(true))
            .onChange(of: isFrontWindow && scene != nil ? center.current : nil, initial: true) { _, alert in
                // Only the center: holding this view would hold `alertWindow`, which would then never let go of itself.
                alertWindow.show(alert, in: scene) { [center] in center.dismissCurrent() }
            }
            .task(id: center.current == nil && center.hasWaiting) {
                guard center.current == nil, center.hasWaiting else { return }
                // Let the dismissed alert finish leaving before the next one arrives.
                try? await Task.sleep(for: .milliseconds(400))
                center.showNext()
            }
    }
}

/// Reports the window scene it is in. It says nothing on leaving one: a full-screen cover takes the views beneath it
/// out of their window, and the scene is still theirs.
private struct SceneReader: UIViewRepresentable {
    let onScene: (UIWindowScene) -> Void

    func makeUIView(context: Context) -> SceneView {
        let view = SceneView()
        view.isUserInteractionEnabled = false
        view.onScene = onScene
        return view
    }

    func updateUIView(_ uiView: SceneView, context: Context) { uiView.onScene = onScene }

    final class SceneView: UIView {
        var onScene: ((UIWindowScene) -> Void)?

        override func didMoveToWindow() {
            super.didMoveToWindow()
            guard let scene = window?.windowScene else { return }
            // Later: this may run while SwiftUI is updating its views, which is no time to change their state.
            Task { onScene?(scene) }
        }
    }
}

extension View {
    /// Presents `center`'s errors as a system alert over whatever the window has open, in the front window only. Apply
    /// once per window, on the authenticated shell.
    func errorAlertHost(_ center: ErrorAlertCenter, isFrontWindow: Bool) -> some View {
        modifier(ErrorAlertHost(center: center, isFrontWindow: isFrontWindow))
    }
}
