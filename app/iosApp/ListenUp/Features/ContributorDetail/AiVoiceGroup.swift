import SwiftUI

/// On the page of an AI voice that was stored as a contributor: what it is, and a row that marks all of its books as
/// narrated by AI. It asks first, with an alert, since they can't be put back together.
struct AiVoiceGroup: View {
    /// How many books it narrates, ones this reader can't see included.
    let books: Int
    let isMarking: Bool
    let onMark: () -> Void

    @State private var isAsking = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 2) {
                Text(String(localized: "contributor.ai_voice_title"))
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
                Text(Self.counted(
                    books, one: "contributor.ai_voice_body_one", many: "contributor.ai_voice_body"
                ))
                .font(.subheadline)
                .foregroundStyle(.secondary)
            }
            .padding(.vertical, Spacing.s)
            Divider()
            Button { isAsking = true } label: {
                Text(Self.counted(
                    books, one: "contributor.ai_voice_mark_row_one", many: "contributor.ai_voice_mark_row"
                ))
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
        .alert(
            Self.counted(
                books, one: "contributor.ai_voice_confirm_title_one", many: "contributor.ai_voice_confirm_title"
            ),
            isPresented: $isAsking
        ) {
            Button(Self.counted(books, one: "contributor.ai_voice_mark_one", many: "contributor.ai_voice_mark")) {
                onMark()
            }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: {
            Text(Self.counted(
                books, one: "contributor.ai_voice_confirm_body_one", many: "contributor.ai_voice_confirm_body"
            ))
        }
    }

    static func counted(_ count: Int, one: String.LocalizationValue, many: String.LocalizationValue) -> String {
        count == 1 ? String(localized: one) : String(format: String(localized: many), count)
    }
}

#Preview("AiVoiceGroup") {
    AiVoiceGroup(books: 6, isMarking: false, onMark: {})
        .padding()
        .background(Color.luSurface)
}
