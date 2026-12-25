import SwiftUI

extension EnvironmentValues {
    /// Asks the server again what it can do. Resolved at each call, so it is always the open profile's server.
    @Entry var askServerAgain: @MainActor () -> Void = { Dependencies.shared.askServerAgain() }
}

/// Hosts the explanation of an option the connected server may not support.
///
/// `content` gets what a tap does while the option is unavailable, open the explanation, or nil while the option works.
struct ExplainedOption<Content: View>: View {
    let name: ExplainedName
    let availability: OptionAvailability
    let content: (_ explain: (() -> Void)?) -> Content

    @State private var isExplaining = false

    init(
        _ name: ExplainedName,
        _ availability: OptionAvailability,
        @ViewBuilder content: @escaping (_ explain: (() -> Void)?) -> Content
    ) {
        self.name = name
        self.availability = availability
        self.content = content
    }

    var body: some View {
        let explain: (() -> Void)? = availability.isAvailable ? nil : { isExplaining = true }
        // The stack holds the sheet's place. In a list the sheet would otherwise belong to whichever content is showing,
        // and SwiftUI closes it by itself once the option has turned gray on screen.
        ZStack { content(explain) }
            .serverSupportSheet(name, availability, isPresented: $isExplaining)
    }
}

extension View {
    /// Explains why `name` can't be used on the connected server, in a small sheet, and asks the server again as it
    /// opens. Should the option turn out to work, the sheet closes: what it says is no longer true.
    ///
    /// A sheet, not an alert. HIG, Alerts: "Avoid using an alert merely to provide information."
    func serverSupportSheet(
        _ name: ExplainedName,
        _ availability: OptionAvailability,
        isPresented: Binding<Bool>
    ) -> some View {
        modifier(ServerSupportSheetModifier(name: name, availability: availability, isPresented: isPresented))
    }
}

private struct ServerSupportSheetModifier: ViewModifier {
    let name: ExplainedName
    let availability: OptionAvailability
    @Binding var isPresented: Bool

    @Environment(\.askServerAgain) private var askServerAgain

    func body(content: Content) -> some View {
        content
            .sheet(isPresented: $isPresented) {
                ServerSupportSheet(explanation: ServerSupportExplanation(name, availability))
            }
            .onChange(of: isPresented) { _, isPresented in
                if isPresented { askServerAgain() }
            }
            .onChange(of: availability) { _, availability in
                if availability.isAvailable { isPresented = false }
            }
    }
}

/// The explanation: a title, a close button and a paragraph or two, as tall as its words and scrolling when they don't
/// fit.
struct ServerSupportSheet: View {
    /// Nil once the option works, while the sheet is on its way out.
    let explanation: ServerSupportExplanation?

    @Environment(\.dismiss) private var dismiss
    /// What the sheet last had to say, kept on screen until it has gone.
    @State private var shown: ServerSupportExplanation?
    @State private var height: CGFloat = 0

    var body: some View {
        ScrollView {
            if let words = explanation ?? shown {
                VStack(alignment: .leading, spacing: Spacing.s) {
                    HStack(alignment: .top, spacing: Spacing.s) {
                        Text(words.title)
                            .font(.title3.bold())
                            .accessibilityAddTraits(.isHeader)
                            .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, alignment: .leading)
                        Button(role: .close) { dismiss() } label: {
                            Label(String(localized: "common.close"), systemImage: "xmark")
                                .labelStyle(.iconOnly)
                                .frame(minWidth: 30, minHeight: 30)
                        }
                        .buttonStyle(.glass)
                        .buttonBorderShape(.circle)
                    }
                    ForEach(words.paragraphs, id: \.self) { Text($0) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, Spacing.l)
                .padding(.vertical, Spacing.xl)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
            }
        }
        .scrollBounceBehavior(.basedOnSize)
        .presentationDetents(height > 0 ? [.height(height)] : [.medium])
        .presentationDragIndicator(.visible)
        .onChange(of: explanation, initial: true) { _, explanation in
            if let explanation { shown = explanation }
        }
    }
}

#Preview("ServerSupportSheet") {
    Color.luSurface.sheet(isPresented: .constant(true)) {
        ServerSupportSheet(explanation: ServerSupportExplanation(
            .label("Bedtime"), .needsNewerServer(needed: "0.9.21", running: "0.9.1", isAdmin: true)
        ))
    }
}
