import SwiftUI
import Shared

/// Signing another device in from this one: its code, when that is typed, and then whether to.
///
/// One sheet from beginning to end, as tall as what it holds. The app has no snackbars on iOS, so the sheet itself says
/// how it ended and then leaves.
struct ApproveDeviceSheet: View {
    let state: ApproveDeviceValue
    let actions: ApproveDeviceActions
    let onClose: () -> Void

    @State private var isMakingPin = false
    /// How tall the current step is, or the one before while it is being laid out.
    @State private var height: CGFloat = 0
    @Environment(\.accessibilityVoiceOverEnabled) private var isVoiceOverOn
    @Environment(\.accessibilitySwitchControlEnabled) private var isSwitchControlOn

    /// How long the sheet says how it ended before it leaves.
    private static let goodbye = Duration.seconds(2)

    /// Somebody who gets around with VoiceOver or Switch Control needs longer than that, so they close it themselves.
    private var staysOpen: Bool { isVoiceOverOn || isSwitchControlOn }

    private var isPinOpen: Bool {
        if case .pinNeeded = state { isMakingPin } else { false }
    }

    private var isTyping: Bool {
        if case .enterCode = state { true } else { false }
    }

    var body: some View {
        content
            .background(Color.luSurface.ignoresSafeArea())
            .presentationDetents(isTyping || isPinOpen ? [.large] : [height > 0 ? .height(height) : .medium])
            .presentationDragIndicator(.visible)
            .presentationSizing(DeviceSheetSizing(isFitted: !isPinOpen))
            .interactiveDismissDisabled(state.isAnswering)
            .haptic(.commit, trigger: isApproved)
            .onChange(of: state.step) {
                isMakingPin = false
                // VoiceOver goes to the new step; the sheet it is in was already open.
                UIAccessibility.post(notification: .screenChanged, argument: nil)
            }
            .task(id: isOver && !staysOpen) {
                guard isOver, !staysOpen else { return }
                try? await Task.sleep(for: Self.goodbye)
                if !Task.isCancelled { onClose() }
            }
    }

    private var isApproved: Bool {
        if case .approved = state { true } else { false }
    }

    private var isOver: Bool { isApproved || state == .declined }

    @ViewBuilder
    private var content: some View {
        switch state {
        case .enterCode(let isChecking, let problem):
            NavigationStack {
                DeviceCodeEntryView(
                    isChecking: isChecking, problem: problem, onCode: actions.enterCode, onCancel: onClose
                )
            }
            .frame(idealHeight: DeviceSheetSizing.typingHeight)
        case .lookingUp(nil):
            DeviceSheetStep(height: $height) { CheckingTheCode() } actions: { EscapeKey(action: onClose) }
        case .lookingUp(let problem?):
            DeviceSheetStep(height: $height) {
                DeviceMessage(systemImage: problem.systemImage, title: problem.title, texts: [problem.detail])
            } actions: {
                Button(action: actions.retry) {
                    ActionLabel(title: String(localized: "common.try_again").titleStyled)
                }
                .prominentAction()
                closeButton
            }
        case .asking(let question):
            DeviceSheetStep(height: $height) { DeviceQuestion(question: question) } actions: { answers(question) }
        case .pinNeeded(let deviceName, let person):
            if isMakingPin { pinSteps(person) } else { pinNeeded(deviceName) }
        case .otherServer(let theirs, let ours):
            DeviceSheetStep(height: $height) { otherServer(theirs: theirs, ours: ours) } actions: { closeButton }
        case .approved(let deviceName):
            ending(
                systemImage: "checkmark", isGood: true,
                title: deviceName.map { String(localized: .deviceSignInApproved($0)) }
                    ?? String(localized: "device_sign_in.approved_unknown")
            )
        case .declined:
            ending(systemImage: "xmark", isGood: false, title: String(localized: "device_sign_in.declined"))
        }
    }

    // MARK: - Steps

    private var closeButton: some View {
        DeviceGrayButton(title: String(localized: "common.close"), action: onClose).keyboardShortcut(.cancelAction)
    }

    @ViewBuilder
    private func answers(_ question: DeviceQuestionValue) -> some View {
        let decline = String(localized: "device_sign_in.decline").titleStyled
        if question.isAnswering {
            Button(action: actions.approve) {
                HStack(spacing: Spacing.xs) {
                    ProgressView().tint(.secondary)
                    Text(String(localized: "device_sign_in.approving").titleStyled)
                }
                .foregroundStyle(.secondary)
            }
            .buttonStyle(WaitingAnswerStyle())
            .disabled(true)
            Button(decline, action: actions.decline)
                .foregroundStyle(.tertiary)
                .buttonStyle(WaitingAnswerStyle())
                .disabled(true)
        } else {
            Button(action: actions.approve) {
                ActionLabel(title: String(localized: "device_sign_in.approve").titleStyled)
            }
            .prominentAction()
            DeviceGrayButton(title: decline, action: actions.decline)
        }
        EscapeKey(action: onClose).disabled(question.isAnswering)
    }

    private func pinNeeded(_ deviceName: String?) -> some View {
        DeviceSheetStep(height: $height) {
            DeviceMessage(
                systemImage: "lock.fill", title: String(localized: "device_sign_in.pin_title").titleStyled,
                texts: [
                    deviceName.map { String(localized: .deviceSignInPinText($0)) }
                        ?? String(localized: "device_sign_in.pin_text_unknown")
                ]
            )
        } actions: {
            Button { isMakingPin = true } label: {
                ActionLabel(title: String(localized: "device_sign_in.pin_make").titleStyled)
            }
            .prominentAction()
            DeviceGrayButton(title: String(localized: "profiles.not_now").titleStyled, action: onClose)
                .keyboardShortcut(.cancelAction)
        }
    }

    /// The shared state goes back to the question by itself once there is a PIN.
    private func pinSteps(_ person: ProfileFaceValue) -> some View {
        NavigationStack {
            WithObserver { _ in
                PinSetupObserver()
            } content: { observer in
                PinSetupView(observer: observer, face: person) { end in
                    if end == .left { isMakingPin = false }
                }
            }
        }
    }

    private func otherServer(theirs: String?, ours: String?) -> some View {
        DeviceMessage(
            systemImage: "server.rack",
            title: theirs.map { String(localized: .deviceSignInOtherTitle($0)) }
                ?? String(localized: "device_sign_in.other_title_unnamed"),
            texts: [
                ours.map { String(localized: .deviceSignInOtherText($0, DeviceNoun.current)) }
                    ?? String(localized: .deviceSignInOtherTextUnnamed(DeviceNoun.current)),
                theirs.map { String(localized: .deviceSignInOtherDo($0)) }
                    ?? String(localized: "device_sign_in.other_do_unnamed")
            ]
        )
    }

    private func ending(systemImage: String, isGood: Bool, title: String) -> some View {
        DeviceSheetStep(height: $height) {
            DeviceMessage(systemImage: systemImage, isGood: isGood, title: title)
        } actions: {
            if staysOpen { closeButton } else { EscapeKey(action: onClose) }
        }
    }
}

/// On an iPad, a form's width and only as tall as its content; a whole form while a PIN is made. An iPhone goes by the
/// detents.
private struct DeviceSheetSizing: PresentationSizing {
    let isFitted: Bool

    /// The bar, a line, the boxes and room for two lines about a problem.
    static let typingHeight: CGFloat = 260

    func proposedSize(for root: PresentationSizingRoot, context: PresentationSizingContext) -> ProposedViewSize {
        let form: FormPresentationSizing = .form
        return isFitted
            ? form.fitted(horizontal: false, vertical: true).proposedSize(for: root, context: context)
            : form.proposedSize(for: root, context: context)
    }
}

/// One step of the sheet: words that scroll once they don't fit, over buttons that stay where they are.
struct DeviceSheetStep<Words: View, Actions: View>: View {
    @Binding var height: CGFloat
    @ViewBuilder var words: Words
    @ViewBuilder var actions: Actions

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var wordsHeight: CGFloat = 0
    @State private var actionsHeight: CGFloat = 0

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                words
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal, Spacing.l)
                    .padding(.top, Spacing.xxl)
                    .padding(.bottom, Spacing.m)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { wordsHeight = $0 }
            }
            .scrollBounceBehavior(.basedOnSize)
            if dynamicTypeSize.isAccessibilitySize { Divider() }
            VStack(spacing: Spacing.s) { actions }
                .padding(.horizontal, Spacing.l)
                .padding(.vertical, Spacing.xs)
                .padding(.bottom, DeviceNoun.isPad ? Spacing.m : 0)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { actionsHeight = $0 }
        }
        .onChange(of: wordsHeight + actionsHeight, initial: true) { _, total in
            if wordsHeight > 0 { height = total }
        }
    }
}

/// A picture, a title and a line or two.
private struct DeviceMessage: View {
    let systemImage: String
    var isGood = false
    let title: String
    var texts: [String] = []

    var body: some View {
        VStack(spacing: Spacing.m) {
            Image(systemName: systemImage)
                .font(.system(size: 28, weight: .semibold)) // decorative fixed size
                .foregroundStyle(isGood ? Color.luOnTint : .primary)
                .frame(width: 64, height: 64)
                .background(isGood ? Color.listenUpOrange : Color.luFill, in: .circle)
                .accessibilityHidden(true)
            Text(title).font(.title2.bold()).accessibilityAddTraits(.isHeader)
            ForEach(texts, id: \.self) { Text($0).foregroundStyle(.secondary) }
        }
        .multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct CheckingTheCode: View {
    /// About as tall as the question, which then arrives without a jump.
    @ScaledMetric private var height: CGFloat = 480

    var body: some View {
        VStack(spacing: Spacing.m) {
            ProgressView().controlSize(.large)
            Text(String(localized: "device_sign_in.checking"))
        }
        .accessibilityElement(children: .combine)
        .frame(minHeight: height)
    }
}

/// The question, and what to compare with the other device's screen.
private struct DeviceQuestion: View {
    let question: DeviceQuestionValue

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var isLarge: Bool { dynamicTypeSize.isAccessibilitySize }

    var body: some View {
        VStack(alignment: isLarge ? .leading : .center, spacing: Spacing.m) {
            if !isLarge {
                UserAvatarView(userId: question.person.userId, fallbackName: question.person.name, size: 72)
                    .accessibilityHidden(true)
            }
            Text(question.title).font(.title2.bold()).accessibilityAddTraits(.isHeader)
            card
            Text(String(localized: "device_sign_in.warning"))
            if let problem = question.problem { DeviceProblemText(problem: problem) }
        }
        .multilineTextAlignment(isLarge ? .leading : .center)
        .fixedSize(horizontal: false, vertical: true)
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            HStack(spacing: Spacing.s) {
                Image(systemName: DeviceRowModel.symbolName(for: question.glyph))
                    .font(.system(size: 20, weight: .medium)) // decorative fixed size
                    .frame(width: 44, height: 44)
                    .background(Color.luFill, in: .rect(cornerRadius: Radius.m))
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(question.cardTitle).fontWeight(.semibold)
                    if let detail = question.cardDetail {
                        Text(detail).font(.subheadline).foregroundStyle(.secondary)
                    }
                }
            }
            .accessibilityElement(children: .combine)
            if let server = question.serverName {
                Divider()
                fact(String(localized: "device_sign_in.server")) { Text(server) }
            }
            Divider()
            fact(String(localized: "device_sign_in.code_on_screen").titleStyled) {
                Text(question.code)
                    .font(.title3.bold())
                    .tracking(1)
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                    .speechSpellsOutCharacters()
            }
        }
        .multilineTextAlignment(.leading)
        .padding(Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.luSurface2, in: .rect(cornerRadius: Radius.xl))
    }

    /// A label and its value on one line, or on two at the accessibility sizes.
    private func fact(_ label: String, @ViewBuilder value: () -> some View) -> some View {
        let layout = isLarge
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(spacing: Spacing.s))
        return layout {
            Text(label).foregroundStyle(.secondary)
            if !isLarge { Spacer(minLength: 0) }
            value()
        }
        .accessibilityElement(children: .combine)
    }
}

/// The answer that isn't the preferred one: gray, and as large as the one that is.
private struct DeviceGrayButton: View {
    let title: String
    let action: () -> Void

    var body: some View {
        Button(action: action) { ActionLabel(title: title).foregroundStyle(Color.primary) }
            .buttonStyle(.bordered)
            .controlSize(.large)
            .tint(.gray)
    }
}

/// An answer while one is on its way: still readable, where the system's disabled buttons all but vanish into the sheet.
private struct WaitingAnswerStyle: ButtonStyle {
    /// Around a line of headline text it makes the large buttons' 50 points, so the sheet keeps its height.
    @ScaledMetric(relativeTo: .headline) private var verticalPadding: CGFloat = 15

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .frame(maxWidth: .infinity)
            .padding(.vertical, verticalPadding)
            .background(Color.luFill, in: .capsule)
    }
}

/// Escape leaves without answering, on a step whose buttons all answer.
private struct EscapeKey: View {
    let action: () -> Void

    var body: some View {
        Button("", action: action)
            .keyboardShortcut(.cancelAction)
            .frame(width: 0, height: 0)
            .opacity(0)
            .accessibilityHidden(true)
    }
}
