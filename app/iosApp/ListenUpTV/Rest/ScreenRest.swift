import SwiftUI
import UIKit

/// Whether the screen rests: dark, until somebody touches the remote.
///
/// tvOS has a screen saver of its own, which comes when the person has set it to, or never. Until then a bright page
/// could stand still for hours.
@Observable
final class ScreenRest {
    static let shared = ScreenRest()

    /// Counts up with every touch and press, so that a page can wait for the next one.
    private(set) var touches = 0
    private(set) var isResting = false
    /// From the library that is open. Empty while none is: then nobody's books show.
    var covers: [BookRow] = []

    /// Of the book that played as the screen began to rest, made while its page still showed.
    @ObservationIgnored private(set) var pictures: RestingPictures?
    @ObservationIgnored private var darkness: UIWindow?
    @ObservationIgnored private weak var lit: UIWindow?
    /// Had the focus when the screen went dark: the library, or an alert over it.
    @ObservationIgnored private weak var focused: UIWindow?

    /// The screen has them now, and lets them go with the book they are of.
    func letGoOfPictures() { pictures = nil }

    func touched() { touches += 1 }

    /// Watches the window's touches and presses, without taking any.
    func watch(_ window: UIWindow) {
        guard lit !== window else { return }
        lit = window
        let watcher = RemoteWatcher()
        watcher.onTouch = { [weak self] in self?.touched() }
        window.addGestureRecognizer(watcher)
    }

    /// How long the page takes to melt away, and to come back.
    private static let comesIn = 2.5
    private static let goesIn = 0.25

    /// Makes the pictures first, while the page still shows. A touch meanwhile cancels the task, and nothing changes.
    func rest() async {
        guard !isResting, TelevisionPlayer.isListening, let player = TelevisionPlayer.holdingBook else {
            show(nil)
            return
        }
        let pictures = await RestingPainter.paint(player.observer.loadedBook)
        if !Task.isCancelled { show(pictures) }
    }

    /// A window of its own, so that it covers whatever is open and takes the press that wakes the screen.
    private func show(_ pictures: RestingPictures?) {
        guard !isResting, let scene = lit?.windowScene, scene.activationState == .foregroundActive else { return }
        isResting = true
        self.pictures = pictures
        darkness?.isHidden = true
        focused = scene.keyWindow
        let window = UIWindow(windowScene: scene)
        window.windowLevel = .alert + 1
        window.isOpaque = false
        window.backgroundColor = .clear
        window.rootViewController = RestingController { [weak self] in self?.wake() }
        window.alpha = 0
        window.makeKeyAndVisible()
        darkness = window
        UIView.animate(withDuration: Self.comesIn, delay: 0, options: [.curveEaseInOut, .allowUserInteraction]) {
            window.alpha = 1
        }
    }

    func wake() {
        touched()
        guard isResting else { return }
        isResting = false
        pictures = nil
        guard let window = darkness else { return }
        // The picture that is on its way in goes back from where it is. The window keeps the presses until it is gone:
        // a finger touches the remote before it presses it, and that press must not reach the page underneath either.
        UIView.animate(
            withDuration: Self.goesIn, delay: 0, options: [.curveEaseInOut, .beginFromCurrentState]
        ) {
            window.alpha = 0
        } completion: { [weak self] _ in
            window.isHidden = true
            window.rootViewController = nil
            guard let self, darkness === window else { return }
            darkness = nil
            (focused ?? lit)?.makeKeyAndVisible()
        }
    }
}

/// Sees every touch and press of a window, and leaves them all to whoever they are for.
private final class RemoteWatcher: UIGestureRecognizer {
    var onTouch: (() -> Void)?

    init() {
        super.init(target: nil, action: nil)
        allowedTouchTypes = [NSNumber(value: UITouch.TouchType.indirect.rawValue)]
        allowedPressTypes = [
            UIPress.PressType.upArrow, .downArrow, .leftArrow, .rightArrow, .select, .menu, .playPause
        ].map { NSNumber(value: $0.rawValue) }
        cancelsTouchesInView = false
        delaysTouchesEnded = false
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        onTouch?()
        state = .failed
    }

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent) {
        onTouch?()
        state = .failed
    }
}

/// The dark screen. Any touch wakes it and does nothing else, except Play/Pause, which does what it always does.
private final class RestingController: UIHostingController<RestingScreen> {
    private let onWake: () -> Void

    init(onWake: @escaping () -> Void) {
        self.onWake = onWake
        super.init(rootView: RestingScreen())
        view.backgroundColor = .black
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { nil }

    override var canBecomeFirstResponder: Bool { true }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        becomeFirstResponder()
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) { onWake() }

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        if presses.contains(where: { $0.type == .playPause }) { TelevisionPlayer.togglePlayback() }
    }

    /// Once it is let go: what is left of the press must not reach the page underneath.
    override func pressesEnded(_ presses: Set<UIPress>, with event: UIPressesEvent?) { onWake() }
}

/// Lets the screen rest when nobody has touched the remote for a while.
struct RestsWhenLeftAlone: ViewModifier {
    let isListening: Bool

    @State private var rest = ScreenRest.shared
    @Environment(\.scenePhase) private var scenePhase

    private struct Wait: Equatable {
        let touches: Int
        let isListening: Bool
        let isOnScreen: Bool
    }

    func body(content: Content) -> some View {
        content
            .background { WindowReader { rest.watch($0) } }
            // The system's keyboard has a window of its own, whose touches never come by here.
            .onReceive(NotificationCenter.default.publisher(for: UITextField.textDidChangeNotification)) { _ in
                rest.touched()
            }
            .task(id: Wait(touches: rest.touches, isListening: isListening, isOnScreen: scenePhase == .active)) {
                // Whoever comes back to the app finds it as they left it.
                guard scenePhase == .active else {
                    if scenePhase == .background { rest.wake() }
                    return
                }
                try? await Task.sleep(for: RestRules.wait(isListening: isListening))
                if !Task.isCancelled { await rest.rest() }
            }
    }
}

private struct WindowReader: UIViewRepresentable {
    let onWindow: (UIWindow) -> Void

    func makeUIView(context: Context) -> Reader { Reader(onWindow: onWindow) }

    func updateUIView(_ view: Reader, context: Context) {}

    final class Reader: UIView {
        private let onWindow: (UIWindow) -> Void

        init(onWindow: @escaping (UIWindow) -> Void) {
            self.onWindow = onWindow
            super.init(frame: .zero)
            isUserInteractionEnabled = false
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) { nil }

        override func didMoveToWindow() {
            if let window { onWindow(window) }
        }
    }
}
