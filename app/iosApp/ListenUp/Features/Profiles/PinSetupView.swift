import SwiftUI
@preconcurrency import Shared

/// What someone is offered about their own PIN.
enum PinOfferValue: Equatable {
    /// Their server knows no PINs, so nothing about profiles shows.
    case nothing
    case add, change
}

/// Where someone is in setting their PIN, from inside their own library.
enum PinSetupValue: Equatable {
    case closed, starting
    case enterPassword(PasswordStep)
    case resetPassword(email: String)
    case enterCurrentPin(isOnline: Bool, isChecking: Bool, problem: PinProblemValue?)
    case choosePin(isSecondTime: Bool, isSaving: Bool, problem: NewPinProblemValue?)
    case handOver, readyToAdd
    case saved(isNew: Bool)

    struct PasswordStep: Equatable {
        var firstName: String
        var reason: PasswordReasonValue
        var isOnline = true
        var isSaving = false
        var problem: PasswordProblemValue?
    }
}

/// Follows the shared `PinSetupViewModel`.
@Observable
final class PinSetupObserver {
    private(set) var offer = PinOfferValue.nothing
    private(set) var state = PinSetupValue.closed

    private let viewModel: PinSetupViewModel
    private let bridge = FlowBridge.endingWithProfile()

    init(viewModel: PinSetupViewModel = KoinHelper.shared.getPinSetupViewModel()) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.offer) { [weak self] in self?.offer = PinOfferValue($0) }
        bridge.bind(viewModel.state) { [weak self] in self?.state = PinSetupValue($0) }
    }

    func start(addingSomeone: Bool) { viewModel.start(goal: addingSomeone ? .addSomeone : .ownPin) }
    func handOver() { viewModel.handOver() }
    func close() { viewModel.close() }
    func back() { viewModel.back() }
    func enterPassword(_ password: String) { viewModel.enterPassword(typed: password) }
    func enterCurrentPin(_ pin: String) { viewModel.enterCurrentPin(pin: pin) }
    func forgotPin() { viewModel.forgotPin() }
    func forgotPassword() { viewModel.forgotPassword() }
    func passwordReset() { viewModel.passwordReset() }
    func choosePin(_ pin: String) { viewModel.choosePin(pin: pin) }
}

extension PinOfferValue {
    init(_ offer: any PinOffer) {
        self = switch offer.sealedType() {
        case .none: .nothing
        case .add: .add
        case .change: .change
        }
    }
}

extension PinSetupValue {
    init(_ state: any PinSetupUiState) {
        self = switch state.sealedType() {
        case .closed: .closed
        case .starting: .starting
        case .enterPassword(let type):
            .enterPassword(PasswordStep(
                firstName: type.value.firstName, reason: PasswordReasonValue(type.value.reason),
                isOnline: type.value.isOnline, isSaving: type.value.isSaving,
                problem: type.value.problem.map { PasswordProblemValue($0) }
            ))
        case .resetPassword(let type): .resetPassword(email: type.value.email)
        case .enterCurrentPin(let type):
            .enterCurrentPin(
                isOnline: type.value.isOnline, isChecking: type.value.isChecking,
                problem: type.value.problem.map { PinProblemValue($0) }
            )
        case .choosePin(let type):
            .choosePin(
                isSecondTime: type.value.isSecondTime, isSaving: type.value.isSaving,
                problem: type.value.problem.map { NewPinProblemValue($0) }
            )
        case .handOver: .handOver
        case .readyToAdd: .readyToAdd
        case .saved(let type): .saved(isNew: type.value.isNew)
        }
    }
}

/// How someone's PIN setup came to an end.
enum PinSetupEnd: Equatable { case left, saved(isNew: Bool), readyToAdd }

/// What a PIN setup can do.
struct PinSetupActions {
    var enterPassword: (String) -> Void = { _ in }
    var enterCurrentPin: (String) -> Void = { _ in }
    var choosePin: (String) -> Void = { _ in }
    var forgotPin: () -> Void = {}
    var forgotPassword: () -> Void = {}
    var passwordReset: () -> Void = {}
    var handOver: () -> Void = {}
    var back: () -> Void = {}
}

extension PinSetupObserver {
    var actions: PinSetupActions {
        PinSetupActions(
            enterPassword: enterPassword, enterCurrentPin: enterCurrentPin, choosePin: choosePin,
            forgotPin: forgotPin, forgotPassword: forgotPassword, passwordReset: passwordReset, handOver: handOver,
            back: back
        )
    }
}

/// Adds or changes the PIN of whoever's library is open, one short step at a time, in the enclosing navigation stack.
struct PinSetupView: View {
    let observer: PinSetupObserver
    let face: ProfileFaceValue
    var isAddingSomeone = false
    let onEnd: (PinSetupEnd) -> Void

    var body: some View {
        PinSetupSteps(
            state: observer.state, face: face, isAddingSomeone: isAddingSomeone, actions: observer.actions
        )
        .onAppear { observer.start(addingSomeone: isAddingSomeone) }
        .onChange(of: observer.state) { _, state in
            switch state {
            case .closed: onEnd(.left)
            case .saved(let isNew): onEnd(.saved(isNew: isNew))
            case .readyToAdd: onEnd(.readyToAdd)
            case .starting, .enterPassword, .resetPassword, .enterCurrentPin, .choosePin, .handOver: break
            }
        }
        .onDisappear { observer.close() }
    }
}

/// Edit Profile's way to a PIN. It is saved at once: the form's Done has nothing to do with it.
struct PinSection: View {
    let observer: PinSetupObserver
    let face: ProfileFaceValue

    var body: some View {
        let hasPin = observer.offer == .change
        ProfileEditSection(
            title: String(localized: "profiles.pin_section"),
            subtitle: hasPin ? String(localized: "profiles.pin_about_set") : String(localized: "profiles.pin_about")
        ) {
            NavigationLink {
                OwnPinView(observer: observer, face: face)
            } label: {
                Text(
                    (hasPin ? String(localized: "profiles.pin_change") : String(localized: "profiles.pin_add"))
                        .titleStyled
                )
            }
        }
    }
}

/// The steps over Edit Profile, until they are done or left.
private struct OwnPinView: View {
    let observer: PinSetupObserver
    let face: ProfileFaceValue

    @Environment(\.dismiss) private var dismiss
    @State private var isSaved = false

    var body: some View {
        PinSetupView(observer: observer, face: face) { end in
            if case .saved(let isNew) = end {
                isSaved = true
                VoiceOverAnnouncement.post(
                    isNew ? String(localized: "profiles.pin_added") : String(localized: "profiles.pin_changed")
                )
            }
            dismiss()
        }
        .haptic(.commit, trigger: isSaved)
    }
}

/// One step of a PIN setup.
struct PinSetupSteps: View {
    let state: PinSetupValue
    let face: ProfileFaceValue
    let isAddingSomeone: Bool
    let actions: PinSetupActions

    var body: some View {
        Group {
            // The reset screens bring the same way back with them.
            if case .resetPassword = state { step } else { step.profileBack(isDisabled: isBusy, action: actions.back) }
        }
        .navigationBarBackButtonHidden()
        .navigationBarTitleDisplayMode(.inline)
    }

    private var isBusy: Bool {
        switch state {
        case .enterPassword(let step): step.isSaving
        case .enterCurrentPin(_, let isChecking, _): isChecking
        case .choosePin(_, let isSaving, _): isSaving
        case .closed, .starting, .resetPassword, .handOver, .readyToAdd, .saved: false
        }
    }

    @ViewBuilder
    private var step: some View {
        switch state {
        case .enterPassword(let step): password(step)
        case .resetPassword(let email):
            ForgotPasswordView(way: .toNewPin(email: email, onReset: actions.passwordReset, onBack: actions.back))
        case .enterCurrentPin(let isOnline, let isChecking, let problem):
            currentPin(isOnline: isOnline, isChecking: isChecking, problem: problem)
        case .choosePin(let isSecondTime, let isSaving, let problem):
            NewPinStage(
                title: String(localized: "profiles.new_pin_title"), text: String(localized: "profiles.new_pin_text"),
                isSecondTime: isSecondTime, isSaving: isSaving, problem: problem, onPin: actions.choosePin
            )
        case .handOver: handOver
        case .closed, .starting, .readyToAdd, .saved:
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color(.systemGroupedBackground).ignoresSafeArea())
        }
    }

    // MARK: - Password

    @ViewBuilder
    private func password(_ step: PinSetupValue.PasswordStep) -> some View {
        let isFirst = step.reason == .noPinYet
        if step.isOnline {
            ProfilePasswordStep(
                title: passwordTitle(step), texts: [passwordText(step)],
                label: isAddingSomeone
                    ? String(localized: .profilesAddFirstLabel(step.firstName))
                    : String(localized: "profiles.password_label"),
                problem: step.problem, isBusy: step.isSaving, onPassword: actions.enterPassword,
                onForgotPassword: actions.forgotPassword
            ) { if isAddingSomeone, isFirst { WhoseTurn(face: face) } }
        } else {
            ProfileMessage(title: passwordTitle(step), texts: [passwordText(step)]) {
                if isAddingSomeone, isFirst { WhoseTurn(face: face) }
            } extra: {
                ErrorBanner(message: offlineText(isFirst: isFirst))
            } actions: {
                EmptyView()
            }
        }
    }

    private func passwordTitle(_ step: PinSetupValue.PasswordStep) -> String {
        switch step.reason {
        case .forgotPin: String(localized: "profiles.password_forgot_title")
        case .tooManyTries: String(localized: "profiles.password_locked_title")
        case .noPinYet:
            isAddingSomeone
                ? String(localized: .profilesAddFirstTitle(step.firstName))
                : String(localized: "profiles.pin_setup_title")
        }
    }

    private func passwordText(_ step: PinSetupValue.PasswordStep) -> String {
        switch step.reason {
        case .forgotPin: String(localized: .profilesPasswordForgotText(step.firstName))
        case .tooManyTries: String(localized: .profilesPasswordLockedText(step.firstName))
        case .noPinYet:
            isAddingSomeone
                ? String(localized: .profilesAddFirstText(DeviceNoun.current))
                : String(localized: .profilesPinSetupText(DeviceNoun.current))
        }
    }

    private func offlineText(isFirst: Bool) -> String {
        if isAddingSomeone { return String(localized: "profiles.add_offline") }
        return isFirst
            ? String(localized: "profiles.pin_add_offline") : String(localized: "profiles.pin_change_offline")
    }

    // MARK: - Current PIN

    @ViewBuilder
    private func currentPin(isOnline: Bool, isChecking: Bool, problem: PinProblemValue?) -> some View {
        if problem == .cantCheck {
            ProfileMessage(
                title: String(localized: "profiles.pin_cant_check_title"),
                texts: [String(localized: .profilesPinCantCheckText(DeviceNoun.current))]
            ) {
                EmptyView()
            } actions: {
                Button(action: actions.back) { ActionLabel(title: String(localized: "common.back")) }
                    .prominentAction()
            }
        } else {
            ProfileStage {
                PinView(
                    step: "current", problem: problem.map { AnyHashable($0) },
                    problemText: currentPinProblem(isOnline: isOnline, problem: problem), isBusy: isChecking,
                    onPin: actions.enterCurrentPin
                ) {
                    PinTitle(
                        title: String(localized: "profiles.pin_current_title"),
                        text: String(localized: "profiles.pin_current_text")
                    )
                } footer: {
                    ProfileQuietButton(title: String(localized: "profiles.pin_forgot"), action: actions.forgotPin)
                        .disabled(isChecking)
                }
            }
        }
    }

    private func currentPinProblem(isOnline: Bool, problem: PinProblemValue?) -> String? {
        if !isOnline { return String(localized: "profiles.pin_change_offline") }
        guard case .wrong(let triesLeft, _) = problem else { return nil }
        return triesLeft > 1
            ? String(localized: .profilesPinCurrentWrong(Int32(triesLeft)))
            : String(localized: "profiles.pin_current_wrong_last")
    }

    // MARK: - Hand over

    private var handOver: some View {
        ProfileMessage(
            title: String(localized: .profilesAddHandoverTitle(DeviceNoun.current)),
            texts: [String(localized: "profiles.add_handover_text")]
        ) {
            HStack(spacing: Spacing.m) {
                UserAvatarView(userId: face.userId, fallbackName: face.name, size: 64)
                Image(systemName: "arrow.forward").font(.title2).foregroundStyle(.secondary)
                AddFace(size: 64)
            }
            .accessibilityHidden(true)
        } actions: {
            Button(action: actions.handOver) {
                ActionLabel(title: String(localized: "profiles.add_handover_go").titleStyled)
            }
            .prominentAction()
            ProfileQuietButton(title: String(localized: "profiles.not_now"), action: actions.back)
        }
    }
}

/// The two people an add takes, and whose turn it is. Steps come and go, so it names people instead of numbers.
private struct WhoseTurn: View {
    let face: ProfileFaceValue

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.s) {
            turn(face.firstName, does: String(localized: "profiles.add_step_you")) {
                UserAvatarView(userId: face.userId, fallbackName: face.name, size: 48)
                    .accessibilityHidden(true)
                    .padding(3)
                    .overlay { Circle().strokeBorder(Color.listenUpOrange, lineWidth: 2) }
            }
            // Level with the middle of the faces.
            Rectangle().fill(Color.luSeparator).frame(width: 40, height: 1).frame(height: 54)
            turn(
                String(localized: "profiles.add_step_new_person"),
                does: String(localized: "profiles.add_step_signs_in")
            ) { AddFace(size: 48).padding(3) }
        }
        .frame(maxWidth: .infinity)
    }

    private func turn(_ name: String, does: String, @ViewBuilder face: () -> some View) -> some View {
        VStack(spacing: 2) {
            face()
            Text(name).font(.footnote.weight(.semibold))
            Text(does).font(.caption).foregroundStyle(.secondary)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: 110)
        .accessibilityElement(children: .combine)
    }
}

/// Letting someone else join this device: a PIN for whoever's library is open if they have none, then their library
/// closes for the new person to sign in.
struct AddProfileView: View {
    let user: ProfileFaceValue
    let onClose: () -> Void

    @State private var cannotAdd = false

    var body: some View {
        NavigationStack {
            WithObserver { _ in
                PinSetupObserver()
            } content: { observer in
                PinSetupView(observer: observer, face: user, isAddingSomeone: true) { end in
                    switch end {
                    case .left: if !cannotAdd { onClose() }
                    case .saved: break
                    case .readyToAdd: leave()
                    }
                }
            }
        }
        .alert(
            String(localized: .profilesNoticeCantAdd(DeviceNoun.current)), isPresented: $cannotAdd
        ) {
            Button(String(localized: "common.ok"), action: onClose)
        }
    }

    private func leave() {
        Task {
            // On success this screen's library closes, and this screen with it.
            let answer = try? await IosProfiles.shared.screens.leaveToAdd()
            if answer != .left { cannotAdd = true }
        }
    }
}
