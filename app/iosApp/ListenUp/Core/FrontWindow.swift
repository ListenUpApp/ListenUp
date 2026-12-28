import Foundation

/// Which window receives something meant for one window only — a notification tap or a book link.
enum FrontWindow {
    /// The front window receives it; before any window has reported (a cold launch), the first
    /// shell to claim it does.
    static func receives(_ sceneID: UUID, frontSceneID: UUID?) -> Bool {
        frontSceneID == nil || frontSceneID == sceneID
    }
}
