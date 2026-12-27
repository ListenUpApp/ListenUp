import Shared
import SwiftUI

/// "Narrated by AI" as the narrators' section shows it: on or off, the sentence under it, and whether the connected
/// server can keep it.
struct AiNarrationChoice: Equatable {
    let isOn: Bool
    /// What being on does here, or nil while it is off. An older server's reason takes its place.
    let note: String?
    let availability: OptionAvailability

    /// The shared note in a switch's words: there is nothing to untick here.
    static func words(for note: AiNarrationNote?) -> String? {
        switch note {
        case .TickedFromDetails?: String(localized: "book.edit_ai_on_from_details")
        case .TakesNarratorsOff?: String(localized: "book.edit_ai_on_takes_names_off")
        case .UntickToAddNarrators?: String(localized: "book.edit_ai_on_no_names")
        default: nil
        }
    }
}

/// The first row of the narrators' section. A switch, as Abridged is. HIG, Toggles: "Use a switch in a list row."
struct AiNarrationRow: View {
    let choice: AiNarrationChoice
    let onChange: (Bool) -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var title: String { String(localized: "book.narrated_by_ai") }

    var body: some View {
        ExplainedOption(.markingAiNarration, choice.availability) { explain in
            if let explain {
                UnavailableRow(
                    title: title,
                    control: .toggle(isOn: choice.isOn),
                    availability: choice.availability,
                    explain: explain
                )
            } else {
                row
            }
        }
        // The sentence changes with the switch, and with names coming and going, out of VoiceOver's sight.
        .onChange(of: choice.note) { _, note in
            if let note { VoiceOverAnnouncement.post(note) }
        }
    }

    /// At the accessibility sizes the switch goes under the words, so a sentence isn't squeezed to a word a line. The
    /// whole row stays one stop for VoiceOver, with the switch's own value and action.
    @ViewBuilder
    private var row: some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: Spacing.xs) {
                words
                toggle.labelsHidden()
            }
            .accessibilityRepresentation { toggle }
        } else {
            toggle
        }
    }

    private var toggle: some View {
        Toggle(isOn: Binding(get: { choice.isOn }, set: { onChange($0) })) { words }
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.body)
            if let note = choice.note {
                Text(note)
                    .font(.footnote)
                    .foregroundStyle(Color.luOnWashSecondary)
            }
        }
        .multilineTextAlignment(.leading)
    }
}

#Preview("AiNarrationRow") {
    Form {
        AiNarrationRow(choice: AiNarrationChoice(isOn: false, note: nil, availability: .available), onChange: { _ in })
        AiNarrationRow(
            choice: AiNarrationChoice(
                isOn: true, note: AiNarrationChoice.words(for: .TakesNarratorsOff), availability: .available
            ),
            onChange: { _ in }
        )
        AiNarrationRow(
            choice: AiNarrationChoice(
                isOn: false, note: nil,
                availability: .needsNewerServer(needed: nil, running: "0.9.21", isAdmin: true)
            ),
            onChange: { _ in }
        )
    }
}
