import SwiftUI

/// A part or book title over the chapters it opens, with Edit beside it. A part also says what became of the track
/// below it, and who decided that.
///
/// On a server that can't keep these titles, Edit fades, the reason stands under the title, and a tap on Edit explains.
struct ChapterMarkerHeader: View {
    let marker: EditorMarker
    let headings: OptionAvailability
    let onEdit: () -> Void
    let onExplain: () -> Void

    private var editLabel: String {
        String(format: String(localized: "chapter_editor.marker_edit_named"), marker.title)
    }

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            VStack(alignment: .leading, spacing: 2) {
                Text(marker.title)
                if let outcome = marker.trackBelow?.outcome {
                    Text(outcome)
                        .font(.footnote)
                        .foregroundStyle(Color.luOnWashSecondary)
                        .textCase(nil)
                }
                UnavailableReason(availability: headings)
                    .textCase(nil)
                    // Edit says it.
                    .accessibilityHidden(true)
            }
            Spacer()
            edit
                .buttonStyle(.borderless)
                .textCase(nil)
        }
    }

    @ViewBuilder
    private var edit: some View {
        if headings.isAvailable {
            Button(String(localized: "chapter_editor.marker_edit"), action: onEdit)
                .accessibilityLabel(editLabel)
        } else {
            Button(action: onExplain) {
                Text(String(localized: "chapter_editor.marker_edit"))
                    .foregroundStyle(Color.primary)
                    .opacity(UnavailableStyle.opacity)
            }
            .speaksReason(editLabel, availability: headings)
        }
    }
}
