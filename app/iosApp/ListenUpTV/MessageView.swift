import SwiftUI

/// A few words in the middle of the screen, and what can be done about them.
struct MessageView<Actions: View>: View {
    var symbol: String?
    let title: String
    let text: String?
    @ViewBuilder let actions: Actions

    var body: some View {
        VStack(spacing: 24) {
            if let symbol {
                Image(systemName: symbol).font(.title).foregroundStyle(.secondary).accessibilityHidden(true)
            }
            VStack(spacing: 24) {
                Text(title)
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                if let text {
                    Text(text).foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: 1100)
            // Three buttons may need more room than the words do.
            HStack(spacing: 32) { actions }
                .padding(.top, Spacing.xl)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// Why something they typed or chose didn't work, in red, and spoken: the focus stays where it is.
struct ProblemText: View {
    let text: String

    var body: some View {
        Text(text)
            .foregroundStyle(.red)
            .onChange(of: text, initial: true) { _, text in VoiceOverAnnouncement.post(text) }
    }
}

extension View {
    /// What Back does here, where the page has a way back at all. Without one Back is left to the system, which leaves
    /// the app or closes the page: an empty action might swallow the press instead.
    @ViewBuilder
    func leadsBack(_ action: (() -> Void)?) -> some View {
        if let action { onExitCommand(perform: action) } else { self }
    }
}
