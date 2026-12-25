import SwiftUI

/// Reports the window scene it is in. It says nothing on leaving one: a full-screen cover takes the views beneath it
/// out of their window, and the scene is still theirs.
struct SceneReader: UIViewRepresentable {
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
