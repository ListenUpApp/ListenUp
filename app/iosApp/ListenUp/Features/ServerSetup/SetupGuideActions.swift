import SwiftUI

/// The way to the setup guide while there is still a list to choose from: one quiet link under it.
struct SetupGuideLine: View {
    @Environment(\.openURL) private var openURL

    var body: some View {
        Button { openURL.setupGuide() } label: {
            Text("\(question) \(guide)")
                .font(.subheadline)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(Self.questionText) \(SetupGuideButton.title)")
        .accessibilityAddTraits(.isLink)
        .accessibilityRemoveTraits(.isButton)
    }

    private static let questionText = String(localized: "connect.setup_guide_question")

    private var question: Text { Text(verbatim: Self.questionText).foregroundStyle(Color.primary) }

    private var guide: Text {
        let mark = Text(Image(systemName: "arrow.up.right"))
        // A no-break space keeps the arrow on the line its words end on.
        return Text("\(Text(verbatim: SetupGuideButton.title + "\u{00A0}"))\(mark)")
            .foregroundStyle(Color.luTintInk)
    }
}

/// The way to the setup guide when there is no server to choose: the page's one prominent action.
struct SetupGuideButton: View {
    static let title = String(localized: "connect.setup_guide_open").titleStyled

    @Environment(\.openURL) private var openURL

    var body: some View {
        Button { openURL.setupGuide() } label: {
            HStack(spacing: Spacing.xs) {
                Text(verbatim: Self.title).multilineTextAlignment(.center)
                Image(systemName: "arrow.up.right").accessibilityHidden(true)
            }
            .font(.headline)
            .frame(maxWidth: .infinity)
        }
        .prominentAction()
    }
}

private extension OpenURLAction {
    func setupGuide() {
        if let url = URL(string: SetupGuide.link) { callAsFunction(url) }
    }
}

#Preview("Setup guide") {
    VStack(spacing: 20) {
        SetupGuideLine()
        SetupGuideButton()
    }
    .padding()
}
