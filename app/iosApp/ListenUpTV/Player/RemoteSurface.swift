import SwiftUI
import UIKit

/// Where the remote works the book: it has the focus, a click plays or pauses, and Left and Right skip.
///
/// UIKit, because SwiftUI's `onMoveCommand` says the same for a press of Left as for a swipe to the left, and a finger
/// that only rests on the remote must not skip.
struct RemoteSurface: UIViewRepresentable {
    struct Actions {
        let click: () -> Void
        /// Left is -1 and Right is 1.
        let press: (_ direction: Int) -> Void
        let letGo: () -> Void
        /// How far a finger has moved across the touch surface since it began to, as a share of its width.
        let swipe: (_ share: Double) -> Void
        let swipeBegan: () -> Void
    }

    struct Spoken: Equatable {
        let label: String
        let value: String
    }

    /// Whether a swipe moves the place in the chapter.
    let isScrubbing: Bool
    let spoken: Spoken
    let actions: Actions

    func makeUIView(context: Context) -> SurfaceView { SurfaceView() }

    func updateUIView(_ view: SurfaceView, context: Context) {
        view.actions = actions
        view.pan.isEnabled = isScrubbing
        view.accessibilityLabel = spoken.label
        view.accessibilityValue = spoken.value
    }

    final class SurfaceView: UIView, UIGestureRecognizerDelegate {
        var actions: Actions?
        let pan = UIPanGestureRecognizer()

        init() {
            super.init(frame: .zero)
            isAccessibilityElement = true
            accessibilityTraits = [.adjustable, .startsMediaSession]
            pan.allowedTouchTypes = [NSNumber(value: UITouch.TouchType.indirect.rawValue)]
            pan.addTarget(self, action: #selector(swiped))
            pan.delegate = self
            addGestureRecognizer(pan)
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) { nil }

        override var canBecomeFocused: Bool { true }

        // A focused view's default is a system halo, and the line shows the focus itself.
        override func didUpdateFocus(in context: UIFocusUpdateContext, with coordinator: UIFocusAnimationCoordinator) {
            if context.previouslyFocusedView === self { actions?.letGo() }
        }

        override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
            var others = presses
            for press in presses {
                switch press.type {
                case .select: actions?.click()
                case .leftArrow: actions?.press(-1)
                case .rightArrow: actions?.press(1)
                default: continue
                }
                others.remove(press)
            }
            if !others.isEmpty { super.pressesBegan(others, with: event) }
        }

        override func pressesEnded(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
            if presses.contains(where: \.isSideways) { actions?.letGo() }
            super.pressesEnded(presses, with: event)
        }

        override func pressesCancelled(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
            if presses.contains(where: \.isSideways) { actions?.letGo() }
            super.pressesCancelled(presses, with: event)
        }

        override func accessibilityActivate() -> Bool {
            actions?.click()
            return true
        }

        override func accessibilityIncrement() { skipOnce(1) }

        override func accessibilityDecrement() { skipOnce(-1) }

        private func skipOnce(_ direction: Int) {
            actions?.press(direction)
            actions?.letGo()
        }

        /// Up and Down go to the buttons.
        override func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
            guard recognizer === pan else { return super.gestureRecognizerShouldBegin(recognizer) }
            let speed = pan.velocity(in: self)
            return abs(speed.x) > abs(speed.y)
        }

        func gestureRecognizer(
            _ recognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer
        ) -> Bool { true }

        @objc private func swiped() {
            switch pan.state {
            case .began: actions?.swipeBegan()
            case .changed: actions?.swipe(pan.translation(in: self).x / max(1, window?.bounds.width ?? bounds.width))
            default: break
            }
        }
    }
}

private extension UIPress {
    var isSideways: Bool { type == .leftArrow || type == .rightArrow }
}
