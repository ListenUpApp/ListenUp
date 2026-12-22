import SwiftUI

extension View {
    /// Lights a `List`/`Form` row for as long as `isLit` is true, to show the eye where a jump landed. The colour fades
    /// in and out, or simply comes and goes under Reduce Motion.
    ///
    /// Everything inside the row can read `\.isRowHighlighted`, for ink that needs a deeper shade on the highlight.
    func rowHighlight(_ isLit: Bool) -> some View {
        modifier(RowHighlightModifier(isLit: isLit))
    }

    /// Destructive red that stays readable while its row is lit. System red is under 3:1 on the highlight, so the
    /// label takes `luDangerInk` there and keeps the system's red the rest of the time.
    func destructiveInkWhileHighlighted() -> some View {
        modifier(DestructiveInkModifier())
    }
}

extension EnvironmentValues {
    /// Whether the enclosing row is lit by `rowHighlight(_:)`.
    @Entry var isRowHighlighted = false
}

private struct RowHighlightModifier: ViewModifier {
    let isLit: Bool

    /// Whether the row's own background is swapped for the highlight's. Only from the moment it lights until it has
    /// faded: a row with a background of its own no longer shows the system's press highlight.
    @State private var isPainted = false

    func body(content: Content) -> some View {
        content
            .environment(\.isRowHighlighted, isLit)
            .listRowBackground(isPainted ? RowHighlightBackground(isLit: isLit) : nil)
            .task(id: isLit) {
                if isLit {
                    isPainted = true
                } else if isPainted {
                    try? await Task.sleep(for: RowHighlightBackground.fade)
                    if !Task.isCancelled { isPainted = false }
                }
            }
    }
}

/// The highlight over the row's own surface, so the fade ends on exactly what the row looks like at rest.
private struct RowHighlightBackground: View {
    static let fade = Duration.milliseconds(350)

    let isLit: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hasAppeared = false

    var body: some View {
        Color.luSurface2
            .overlay {
                Color.luRowHighlight
                    .opacity(isLit && hasAppeared ? 1 : 0)
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.3), value: isLit && hasAppeared)
            }
            .onAppear { hasAppeared = true }
    }
}

private struct DestructiveInkModifier: ViewModifier {
    @Environment(\.isRowHighlighted) private var isRowHighlighted

    func body(content: Content) -> some View {
        if isRowHighlighted {
            content.foregroundStyle(Color.luDangerInk)
        } else {
            content
        }
    }
}

#Preview("RowHighlight") {
    @Previewable @State var isLit = false
    return Form {
        Toggle("Bedtime", isOn: $isLit).rowHighlight(isLit)
        Button("Sign out", role: .destructive) { isLit.toggle() }.rowHighlight(isLit)
    }
}
