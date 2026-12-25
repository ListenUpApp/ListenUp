import SwiftUI

extension View {
    /// Plays [haptic] whenever [trigger] changes, honoring the user's haptics setting. The
    /// idiomatic SwiftUI gate: the `.sensoryFeedback` closure returns `nil` to suppress.
    func haptic<T: Equatable>(_ haptic: Haptic, trigger: T) -> some View {
        modifier(HapticModifier(haptic: haptic, trigger: trigger))
    }
}

private struct HapticModifier<T: Equatable>: ViewModifier {
    /// Nil while nobody's library is open: the setting is one person's, and there is nobody to ask.
    @Environment(HapticsSettings.self) private var settings: HapticsSettings?
    let haptic: Haptic
    let trigger: T

    func body(content: Content) -> some View {
        content.sensoryFeedback(trigger: trigger) { _, _ in
            haptic.feedback(enabled: settings?.isEnabled ?? true)
        }
    }
}
