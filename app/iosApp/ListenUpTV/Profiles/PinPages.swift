import SwiftUI
import TVUIKit

/// The system's own page for digits. It hides them, and says when all four are there.
struct DigitsPage: UIViewControllerRepresentable {
    let title: String
    let text: String
    /// Moves on whenever the boxes have to empty: after a wrong PIN, or for the second time of a new one.
    let round: Int
    let onDigits: (String) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(round: round) }

    func makeUIViewController(context: Context) -> TVDigitEntryViewController {
        let page = TVDigitEntryViewController()
        page.numberOfDigits = PinEntry.length
        page.isSecureDigitEntry = true
        return page
    }

    func updateUIViewController(_ page: TVDigitEntryViewController, context: Context) {
        page.titleText = title
        page.promptText = text
        page.entryCompletionHandler = onDigits
        guard context.coordinator.round != round else { return }
        context.coordinator.round = round
        page.clearEntry(animated: true)
    }

    final class Coordinator {
        var round: Int
        init(round: Int) { self.round = round }
    }
}

/// The PIN that opens one person's library.
struct EnterPinView: View {
    let pin: EnterPinValue
    let onPin: (String) -> Void
    let onTryAgain: () -> Void
    let onBack: () -> Void

    private struct Answer: Equatable {
        let isChecking: Bool
        let problem: PinProblemValue?
    }

    @State private var round = 0

    var body: some View {
        Group {
            if pin.problem == .cantCheck {
                MessageView(
                    title: String(localized: "profiles.pin_cant_check_title"),
                    text: String(localized: .profilesPinCantCheckText(DeviceNoun.current))
                ) {
                    Button(String(localized: "profiles.try_again").titleStyled, action: onTryAgain)
                    Button(String(localized: "profiles.back_to_list").titleStyled, action: onBack)
                }
            } else {
                DigitsPage(
                    title: pin.face.shownName, text: pin.problemText ?? pin.prompt, round: round, onDigits: onPin
                )
                .ignoresSafeArea()
            }
        }
        .onExitCommand(perform: onBack)
        // Checked, and still here: it was wrong. A quick answer may leave no checking to be seen, only fewer tries left.
        .onChange(of: Answer(isChecking: pin.isChecking, problem: pin.problem)) { _, now in
            if !now.isChecking { round += 1 }
        }
        .onChange(of: pin.problemText) { _, text in if let text { VoiceOverAnnouncement.post(text) } }
    }
}

/// A new PIN, typed twice.
struct ChoosePinView: View {
    let pin: ChoosePinValue
    let onPin: (String) -> Void
    let onKeepAdding: () -> Void
    let onStopAdding: () -> Void
    let onBack: () -> Void

    @State private var round = 0
    @State private var asksToStop = false

    var body: some View {
        DigitsPage(
            title: (pin.isSecondTime ? String(localized: "profiles.new_pin_again_title") : pin.title).titleStyled,
            text: pin.problem?.text
                ?? (pin.isSecondTime ? String(localized: "profiles.new_pin_again_text") : pin.text),
            round: round, onDigits: onPin
        )
        .ignoresSafeArea()
        .onExitCommand(perform: onBack)
        .onChange(of: pin.isSecondTime) { round += 1 }
        .onChange(of: pin.problem) { _, problem in if let problem { VoiceOverAnnouncement.post(problem.text) } }
        .onChange(of: pin.asksToStop, initial: true) { _, asks in asksToStop = asks }
        .alert(String(localized: .profilesStopTitle(pin.firstName)).titleStyled, isPresented: $asksToStop) {
            Button(String(localized: "profiles.stop_keep").titleStyled, role: .cancel, action: onKeepAdding)
            Button(String(localized: "profiles.stop_confirm").titleStyled, role: .destructive, action: onStopAdding)
        } message: {
            Text(String(localized: .profilesStopText(pin.firstName, DeviceNoun.current)))
        }
    }
}

/// Someone new signed in with their phone and has no PIN. They make one there, and this screen carries on by itself, or
/// they type their password here and make it on the television.
struct MakePinView: View {
    let face: ProfileFaceValue
    let onLook: () -> Void
    let onBack: () -> Void

    @State private var isTypingPassword = false

    var body: some View {
        if isTypingPassword {
            MakePinHereView(face: face) { isMade in
                isTypingPassword = false
                if isMade { onLook() }
            }
        } else {
            PinOnPhoneView(face: face, onLook: onLook, onPassword: { isTypingPassword = true }, onBack: onBack)
        }
    }
}

/// Their password, then the new PIN twice.
private struct MakePinHereView: View {
    let face: ProfileFaceValue
    let onEnd: (_ isMade: Bool) -> Void

    @State private var slot = ObserverSlot<String, PinSetupObserver>()
    /// Tells `ProfileHost` when this is gone: the graph it reads closes then, or becomes a library.
    @State private var screens = ProfileHost.shared.openScreens()

    private var observer: PinSetupObserver { slot.resolve(id: face.id) { PinSetupObserver() } }

    var body: some View {
        content
            .onAppear { observer.start(addingSomeone: false) }
            .onChange(of: observer.state) { _, state in if let isMade = state.hasPin { onEnd(isMade) } }
            .onDisappear {
                observer.close()
                screens.wentAway()
            }
    }

    @ViewBuilder
    private var content: some View {
        switch observer.state {
        case .enterPassword(let step):
            EnterPasswordView(
                password: EnterPasswordValue(
                    face: face, reason: step.reason, isOnline: step.isOnline, isChecking: step.isSaving,
                    problem: step.problem
                ),
                backTitle: String(localized: "common.back"), onPassword: observer.enterPassword, onBack: observer.back
            )
        case .choosePin(let isSecondTime, let isSaving, let problem):
            ChoosePinView(
                pin: ChoosePinValue(
                    firstName: face.firstName, isNewPerson: true, isSecondTime: isSecondTime, isSaving: isSaving,
                    problem: problem
                ),
                onPin: observer.choosePin, onKeepAdding: {}, onStopAdding: {}, onBack: observer.back
            )
        case .closed, .starting, .resetPassword, .enterCurrentPin, .handOver, .readyToAdd, .saved:
            OpeningLibraryView(face: nil)
        }
    }
}

extension PinSetupValue {
    /// Whether they have a PIN now, once that is settled: made here, or on their phone meanwhile. False where they left.
    var hasPin: Bool? {
        switch self {
        case .saved, .enterCurrentPin: true
        case .closed: false
        case .starting, .enterPassword, .resetPassword, .choosePin, .handOver, .readyToAdd: nil
        }
    }
}

/// How to make a PIN on their phone. It looks again by itself.
private struct PinOnPhoneView: View {
    let face: ProfileFaceValue
    let onLook: () -> Void
    let onPassword: () -> Void
    let onBack: () -> Void

    private static let lookAgainAfter: Duration = .seconds(5)

    var body: some View {
        VStack(spacing: 32) {
            FaceView(face: face, size: 160)
            Text(String(localized: .deviceSignInTvPinTitle(face.firstName)).titleStyled)
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            Text(String(localized: .deviceSignInTvPinJoining(face.firstName))).foregroundStyle(.secondary)
            VStack(alignment: .leading, spacing: 16) {
                Text(String(localized: .deviceSignInTvPinWhere(face.firstName))).font(.headline)
                Text(verbatim: "1. \(String(localized: "device_sign_in.tv_pin_step_profile"))")
                Text(verbatim: "2. \(String(localized: "device_sign_in.tv_pin_step_add"))")
            }
            Text(String(localized: "device_sign_in.tv_pin_waits")).foregroundStyle(.secondary)
            HStack(spacing: 32) {
                Button(String(localized: .deviceSignInTvPinPassword(face.firstName)), action: onPassword)
                Button(String(localized: "profiles.back_to_list").titleStyled, action: onBack)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: 1100)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onExitCommand(perform: onBack)
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: Self.lookAgainAfter)
                if !Task.isCancelled { onLook() }
            }
        }
    }
}
