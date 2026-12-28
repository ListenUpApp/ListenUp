import SwiftUI

/// A few words in the middle of the screen, and what can be done about them.
struct MessageView<Actions: View>: View {
    let title: String
    let text: String?
    @ViewBuilder let actions: Actions

    var body: some View {
        VStack(spacing: 24) {
            Text(title)
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            if let text {
                Text(text).foregroundStyle(.secondary)
            }
            HStack(spacing: 32) { actions }
                .padding(.top, Spacing.xl)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: 1100)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
