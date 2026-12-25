import SwiftUI

/// Words, four dots and somewhere to type, for every PIN there is to enter.
///
/// An iPhone uses the system's number pad. An iPad draws its own keys: its number pad can come back as the full
/// keyboard, and ten keys that are always there are safer. A hardware keyboard works on both.
struct PinView<Header: View, Footer: View>: View {
    /// What is being asked for; a PIN's second time is another step than its first.
    let step: String
    /// Why the last PIN wasn't taken.
    var problem: AnyHashable?
    var problemText: String?
    var isBusy = false
    let onPin: (String) -> Void
    @ViewBuilder var header: Header
    @ViewBuilder var footer: Footer

    @State private var entry = PinEntry()
    @FocusState private var isFocused: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    /// A problem is felt once the check that found it is over.
    private struct Verdict: Equatable {
        let step: String
        let problem: AnyHashable?
        let isBusy: Bool
    }

    var body: some View {
        VStack(spacing: Spacing.m) {
            header
            typing
            words
            footer
            if DeviceNoun.isPad {
                PinKeys(entry: entry, onDigit: type).disabled(isBusy)
            }
        }
        .frame(maxWidth: .infinity)
        .onChange(of: step) { entry.startOver() }
        .task(id: Verdict(step: step, problem: problem, isBusy: isBusy)) {
            guard problem != nil, !isBusy else { return }
            if let problemText { VoiceOverAnnouncement.post(problemText) }
            await entry.rejected()
        }
        .haptic(.reject, trigger: entry.rejections)
        .onAppear { isFocused = true }
        .onChange(of: scenePhase) { _, phase in if phase == .active { isFocused = true } }
    }

    // MARK: - Typing

    @ViewBuilder
    private var typing: some View {
        if DeviceNoun.isPad {
            dots
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(String(localized: "profiles.pin_section"))
                .accessibilityValue(entered)
                .focusable()
                .focusEffectDisabled()
                .focused($isFocused)
                .onKeyPress(characters: .decimalDigits) { press in
                    press.characters.compactMap(\.wholeNumberValue).forEach(type)
                    return .handled
                }
                .onKeyPress(.delete) {
                    if !isBusy { entry.delete() }
                    return .handled
                }
        } else {
            // The field takes the number pad's digits; the dots show them.
            dots
                .accessibilityHidden(true)
                .overlay {
                    TextField("", text: field)
                        .keyboardType(.numberPad)
                        .autocorrectionDisabled()
                        .foregroundStyle(.clear)
                        .tint(.clear)
                        .focused($isFocused)
                        .accessibilityLabel(String(localized: "profiles.pin_section"))
                        .accessibilityValue(entered)
                }
        }
    }

    private var field: Binding<String> {
        Binding(
            get: { entry.digits },
            set: { text in
                guard !isBusy, let pin = entry.fieldChanged(to: text) else { return }
                onPin(pin)
            }
        )
    }

    private func type(_ digit: Int) {
        guard !isBusy else { return }
        let pin = entry.type(digit)
        VoiceOverAnnouncement.post(entered)
        if let pin { onPin(pin) }
    }

    private var entered: String { String(localized: .profilesPinEnteredA11Y(Int32(entry.count))) }

    private var dots: some View {
        HStack(spacing: 20) {
            ForEach(0..<PinEntry.length, id: \.self) { index in
                Circle()
                    .fill(index < entry.count ? (entry.isWrong ? Color.red : Color.primary) : Color.clear)
                    .strokeBorder(index < entry.count ? Color.clear : Color.secondary, lineWidth: 1.5)
                    .frame(width: 16, height: 16)
            }
        }
        .padding(Spacing.s)
        .contentShape(.rect)
        .modifier(DotShake(shakes: reduceMotion ? 0 : CGFloat(entry.rejections)))
        .animation(.linear(duration: 0.4), value: entry.rejections)
    }

    // MARK: - What came of it

    @ViewBuilder
    private var words: some View {
        if isBusy {
            LateSpinner()
        } else if let problemText, entry.showsProblem {
            Label(problemText, systemImage: "exclamationmark.triangle.fill")
                .font(.subheadline)
                .foregroundStyle(.red)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

extension PinView where Footer == EmptyView {
    init(
        step: String, problem: AnyHashable? = nil, problemText: String? = nil, isBusy: Bool = false,
        onPin: @escaping (String) -> Void, @ViewBuilder header: () -> Header
    ) {
        self.init(
            step: step, problem: problem, problemText: problemText, isBusy: isBusy, onPin: onPin,
            header: header, footer: { EmptyView() }
        )
    }
}

/// A title and a line under it, above the dots.
struct PinTitle: View {
    let title: String
    let text: String

    var body: some View {
        VStack(spacing: Spacing.xxs) {
            Text(title)
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            Text(text)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// The iPad's ten digits and Delete. The fourth digit submits, so there is no key for that.
private struct PinKeys: View {
    let entry: PinEntry
    let onDigit: (Int) -> Void

    var body: some View {
        Grid(horizontalSpacing: 14, verticalSpacing: 12) {
            ForEach([[1, 2, 3], [4, 5, 6], [7, 8, 9]], id: \.self) { row in
                GridRow { ForEach(row, id: \.self) { key($0) } }
            }
            GridRow {
                Color.clear.gridCellUnsizedAxes([.horizontal, .vertical])
                key(0)
                Button { entry.delete() } label: {
                    Image(systemName: "delete.left")
                        .font(.title2)
                        .frame(width: PinKeyStyle.width, height: PinKeyStyle.height)
                        .contentShape(.capsule)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(String(localized: "profiles.pin_delete"))
            }
        }
    }

    private func key(_ digit: Int) -> some View {
        Button { onDigit(digit) } label: {
            Text(digit, format: .number).font(.title.weight(.medium))
        }
        .buttonStyle(PinKeyStyle())
    }
}

private struct PinKeyStyle: ButtonStyle {
    static let width: CGFloat = 88
    static let height: CGFloat = 64

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .frame(width: Self.width, height: Self.height)
            .background(
                configuration.isPressed ? Color(.systemFill) : Color(.secondarySystemGroupedBackground),
                in: .capsule
            )
            .contentShape(.capsule)
            .hoverEffect()
    }
}

/// Three swings to the side, ending where it began.
private struct DotShake: GeometryEffect {
    var shakes: CGFloat

    var animatableData: CGFloat {
        get { shakes }
        set { shakes = newValue }
    }

    func effectValue(size: CGSize) -> ProjectionTransform {
        ProjectionTransform(CGAffineTransform(translationX: 10 * sin(shakes * .pi * 6), y: 0))
    }
}

/// A spinner that keeps out of the way of an answer that comes at once.
private struct LateSpinner: View {
    @State private var isLate = false

    var body: some View {
        ProgressView()
            .opacity(isLate ? 1 : 0)
            .task {
                try? await Task.sleep(for: .milliseconds(500))
                isLate = !Task.isCancelled
            }
    }
}
