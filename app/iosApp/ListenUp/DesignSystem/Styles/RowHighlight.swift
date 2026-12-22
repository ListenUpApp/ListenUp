import SwiftUI

extension View {
    /// Lights a `List`/`Form` row to show the eye where a jump landed: `strength` runs from 0, the row as it is at rest,
    /// to 1. Nil leaves the row its own background, which is the one that shows the system's press highlight.
    ///
    /// The strength has to come from above the row, animated there: a list reads a row's background from outside it, and
    /// never sees state the row keeps for itself.
    ///
    /// Everything inside the row can read `\.isRowHighlighted`, for ink that needs a deeper shade on the highlight.
    func rowHighlight(_ strength: Double?) -> some View {
        environment(\.isRowHighlighted, (strength ?? 0) > 0)
            .listRowBackground(strength.map { strength in
                // Over the row's own surface, so a fade ends on exactly what the row looks like at rest.
                Color.luSurface2.overlay(Color.luRowHighlight.opacity(strength))
            })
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
    let strength = isLit ? 1.0 : 0
    return Form {
        Toggle("Bedtime", isOn: $isLit.animation()).rowHighlight(strength)
        Button("Sign out", role: .destructive) { withAnimation { isLit.toggle() } }.rowHighlight(strength)
    }
}
