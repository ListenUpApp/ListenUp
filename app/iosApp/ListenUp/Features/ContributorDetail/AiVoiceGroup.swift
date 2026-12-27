import SwiftUI

/// On the page of an AI voice that was stored as a contributor: what it is, and a row that marks all of its books as
/// narrated by AI. It asks first, with an alert, since they can't be put back together.
struct AiVoiceGroup: View {
    let isMarking: Bool
    let onMark: () -> Void

    @State private var isAsking = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 2) {
                Text(String(localized: "contributor.ai_voice_title"))
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
                Text(String(localized: "contributor.ai_voice_body"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .padding(.vertical, Spacing.s)
            Divider()
            Button { isAsking = true } label: {
                Text(String(localized: "contributor.ai_voice_mark_row"))
                    .foregroundStyle(isMarking ? Color.secondary : Color.luTint)
                    .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, alignment: .leading)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(isMarking)
        }
        .padding(.horizontal, Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.luSurface2, in: .rect(cornerRadius: Radius.xl))
        .alert(String(localized: "contributor.ai_voice_confirm_title"), isPresented: $isAsking) {
            Button(String(localized: "contributor.ai_voice_mark")) { onMark() }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: {
            Text(String(localized: "contributor.ai_voice_confirm_body_switch"))
        }
    }
}

#Preview("AiVoiceGroup") {
    AiVoiceGroup(isMarking: false, onMark: {})
        .padding()
        .background(Color.luSurface)
}
