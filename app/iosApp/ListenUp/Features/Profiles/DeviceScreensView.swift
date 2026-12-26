import SwiftUI
@preconcurrency import Shared

/// Follows the shared `DeviceScreens`: what the app shows while nobody's library is open.
@Observable
final class DeviceScreensObserver {
    private(set) var screen: DeviceScreenValue

    private let screens: DeviceScreens
    private let bridge = FlowBridge()

    init(screens: DeviceScreens = IosProfiles.shared.screens) {
        self.screens = screens
        screen = DeviceScreenValue(screens.screen.value)
        bridge.bind(screens.screen) { [weak self] screen in self?.screen = DeviceScreenValue(screen) }
    }

    var people: PeopleActions {
        PeopleActions(
            choose: { [screens] in screens.choose(id: $0) },
            add: { [screens] in screens.addSomeone(withNewAccount: $0) },
            askToRemove: { [screens] in screens.askToRemove(id: $0) },
            yes: { [screens] in screens.answerYes() },
            no: { [screens] in screens.answerNo() },
            noticeShown: { [screens] in screens.noticeShown() }
        )
    }

    func enterPin(_ pin: String) { screens.enterPin(pin: pin) }
    func tryPinAgain() { screens.tryPinAgain() }
    func forgotPin() { screens.forgotPin() }
    func enterPassword(_ password: String) { screens.enterPassword(password: password) }
    func forgotPassword() { screens.forgotPassword() }
    func passwordReset() { screens.passwordReset() }
    func signedIn() { screens.signedIn() }
    func choosePin(_ pin: String) { screens.choosePin(pin: pin) }
    func stopAdding() { screens.stopAdding() }
    func keepAdding() { screens.keepAdding() }
    func back() { _ = screens.back() }
}

/// The window while nobody's library is open. Only the sign-in screens may read the open graph, and they are the only
/// ones here that have one.
struct DeviceScreensView: View {
    @State private var observer = DeviceScreensObserver()

    var body: some View {
        ZStack {
            switch observer.screen {
            case .library:
                OpeningView(face: nil)
            case .opening(let face):
                OpeningView(face: face)
            case .people(let people):
                NavigationStack { PeopleView(people: people, actions: observer.people) }
            case .enterPin(let pin):
                NavigationStack {
                    EnterPinView(
                        pin: pin, onPin: observer.enterPin, onForgot: observer.forgotPin,
                        onTryAgain: observer.tryPinAgain, onBack: observer.back
                    )
                }
            case .enterPassword(let password):
                NavigationStack {
                    EnterPasswordView(
                        password: password, onPassword: observer.enterPassword,
                        onForgotPassword: observer.forgotPassword, onBack: observer.back
                    )
                }
            case .resetPassword(let email):
                ResetPasswordView(email: email, onReset: observer.passwordReset, onBack: observer.back)
            case .signIn(let staying, let startsWithNewAccount):
                JoinDeviceView(
                    staying: staying, startsWithNewAccount: startsWithNewAccount,
                    onSignedIn: observer.signedIn, onBack: observer.back
                )
            case .finishSignIn(let isChecking, let isOffline):
                if isChecking {
                    OpeningView(face: nil)
                } else {
                    NavigationStack {
                        FinishSignInView(isOffline: isOffline, onTryAgain: observer.signedIn, onBack: observer.back)
                    }
                }
            case .choosePin(let pin):
                NavigationStack {
                    ChoosePinView(
                        pin: pin, onPin: observer.choosePin, onKeepAdding: observer.keepAdding,
                        onStopAdding: observer.stopAdding, onBack: observer.back
                    )
                }
            }
        }
        .transition(.opacity)
        .animation(.smooth(duration: 0.25), value: observer.screen.step)
    }
}

/// On the way from one person to the next: only a face, until it takes long enough to need words.
struct OpeningView: View {
    let face: ProfileFaceValue?

    private enum Wait { case none, opening, slow }
    @State private var wait = Wait.none

    var body: some View {
        VStack(spacing: Spacing.m) {
            if let face {
                ProfileFaceView(face: face, size: 96)
                Text(face.shownName).font(.title2.bold())
            }
            if wait != .none {
                ProgressView()
                if let words { Text(words).font(.subheadline).foregroundStyle(.secondary) }
            }
        }
        .multilineTextAlignment(.center)
        .padding(Spacing.xl)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.systemGroupedBackground).ignoresSafeArea())
        .task(id: face) {
            wait = .none
            for (next, after) in [(Wait.opening, Duration.seconds(1)), (.slow, .seconds(3))] {
                do { try await Task.sleep(for: after) } catch { return }
                wait = next
                if let words { VoiceOverAnnouncement.post(words) }
            }
        }
    }

    private var words: String? {
        switch wait {
        case .none: nil
        case .slow: String(localized: "profiles.opening_slow")
        case .opening:
            face.map {
                $0.firstName.isEmpty
                    ? String(localized: "profiles.opening_unnamed") : String(localized: .profilesOpening($0.firstName))
            }
        }
    }
}

/// The keypad that opens one person's library.
struct EnterPinView: View {
    let pin: EnterPinValue
    let onPin: (String) -> Void
    let onForgot: () -> Void
    let onTryAgain: () -> Void
    let onBack: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.verticalSizeClass) private var verticalSizeClass

    var body: some View {
        Group {
            if pin.problem == .cantCheck {
                ProfileMessage(
                    title: String(localized: "profiles.pin_cant_check_title"),
                    texts: [String(localized: .profilesPinCantCheckText(DeviceNoun.current))]
                ) {
                    ProfileFaceView(face: pin.face)
                } actions: {
                    Button(action: onTryAgain) {
                        ActionLabel(title: String(localized: "profiles.try_again").titleStyled)
                    }
                    .prominentAction()
                    ProfileQuietButton(title: String(localized: "profiles.back_to_list"), action: onBack)
                }
            } else {
                keypad
            }
        }
        .profileBack(isDisabled: pin.isChecking, action: onBack)
    }

    private var keypad: some View {
        ProfileStage {
            PinView(
                step: pin.face.id, problem: pin.problem.map { AnyHashable($0) }, problemText: problemText,
                isBusy: pin.isChecking, onPin: onPin
            ) {
                // Large text and a phone on its side need the room more than the face does.
                if !typeSize.isAccessibilitySize, verticalSizeClass != .compact { ProfileFaceView(face: pin.face) }
                PinTitle(
                    title: pin.face.shownName,
                    text: prompt
                )
            } footer: {
                ProfileQuietButton(title: String(localized: "profiles.pin_forgot"), action: onForgot)
                    .disabled(pin.isChecking)
            }
        }
    }

    private var prompt: String {
        if pin.isNewPin { return String(localized: "profiles.pin_is_new") }
        return pin.isAlreadyHere
            ? String(localized: .profilesPinAlreadyHere(DeviceNoun.current)) : String(localized: "profiles.pin_prompt")
    }

    private var problemText: String? {
        guard case .wrong(let triesLeft, let isOffline) = pin.problem else { return nil }
        if triesLeft > 1 { return String(localized: .profilesPinWrong(Int32(triesLeft))) }
        return isOffline
            ? String(localized: "profiles.pin_wrong_last_offline") : String(localized: "profiles.pin_wrong_last")
    }
}

/// Someone's account password, which a new PIN follows. Offline only waiting helps: the form comes back by itself.
struct EnterPasswordView: View {
    let password: EnterPasswordValue
    let onPassword: (String) -> Void
    let onForgotPassword: () -> Void
    let onBack: () -> Void

    private var name: String { password.face.firstName }

    var body: some View {
        Group {
            if password.isOnline {
                ProfilePasswordStep(
                    title: title, texts: texts, label: String(localized: "profiles.password_label"),
                    problem: password.problem, isBusy: password.isChecking, onPassword: onPassword,
                    onForgotPassword: onForgotPassword
                ) { ProfileFaceView(face: password.face) }
            } else {
                offline
            }
        }
        .profileBack(isDisabled: password.isChecking, action: onBack)
    }

    private var title: String {
        switch password.reason {
        case .forgotPin: String(localized: "profiles.password_forgot_title")
        case .tooManyTries: String(localized: "profiles.password_locked_title")
        case .noPinYet: String(localized: .profilesPasswordNoPinTitle(name))
        }
    }

    private var texts: [String] {
        password.reason == .noPinYet ? [text] : [text, String(localized: "profiles.password_elsewhere")]
    }

    private var text: String {
        switch password.reason {
        case .forgotPin: String(localized: .profilesPasswordForgotText(name))
        case .tooManyTries: String(localized: .profilesPasswordLockedText(name))
        case .noPinYet: String(localized: .profilesPasswordNoPinText(name, DeviceNoun.current))
        }
    }

    private var offline: some View {
        let device = DeviceNoun.current
        let title: String
        let texts: [String]
        switch password.reason {
        case .forgotPin:
            title = String(localized: "profiles.forgot_offline_title")
            texts = [String(localized: .profilesForgotOfflineText(device))]
        case .tooManyTries:
            title = String(localized: .profilesLockedOfflineTitle(name))
            texts = [
                String(localized: .profilesLockedOfflineText(name, device)),
                String(localized: .profilesLockedOfflineDo(device)),
                String(localized: .profilesLockedOfflineSafe(name, device))
            ]
        case .noPinYet:
            title = String(localized: .profilesPasswordNoPinTitle(name))
            texts = [String(localized: "profiles.add_offline")]
        }
        let back = password.reason == .forgotPin
            ? String(localized: "profiles.back_to_pin") : String(localized: "profiles.back_to_list")
        return ProfileMessage(title: title, texts: texts) {
            ProfileFaceView(face: password.face)
        } actions: {
            Button(action: onBack) { ActionLabel(title: back.titleStyled) }.prominentAction()
        }
    }
}

/// The screens that reset a forgotten password, on the graph opened for it.
private struct ResetPasswordView: View {
    let email: String
    let onReset: () -> Void
    let onBack: () -> Void

    /// Tells `ProfileHost` when these screens are gone: the graph they read closes then.
    @State private var screens = ProfileHost.shared.openScreens()

    var body: some View {
        NavigationStack {
            ForgotPasswordView(way: .toNewPin(email: email, onReset: onReset, onBack: onBack))
                .navigationBarTitleDisplayMode(.inline)
        }
        .onDisappear { screens.wentAway() }
    }
}

/// The new person has signed in, but whether they have a PIN couldn't be found out.
struct FinishSignInView: View {
    let isOffline: Bool
    let onTryAgain: () -> Void
    let onBack: () -> Void

    var body: some View {
        ProfileMessage(
            title: String(localized: "profiles.add_finish_title"),
            texts: [
                isOffline
                    ? String(localized: "profiles.add_finish_offline") : String(localized: "profiles.add_finish_text")
            ]
        ) {
            EmptyView()
        } actions: {
            Button(action: onTryAgain) { ActionLabel(title: String(localized: "profiles.try_again").titleStyled) }
                .prominentAction()
            ProfileQuietButton(title: String(localized: "profiles.back_to_list"), action: onBack)
        }
        .profileBack(action: onBack)
    }
}

/// A new PIN, typed twice, for someone new or someone who forgot theirs.
struct ChoosePinView: View {
    let pin: ChoosePinValue
    let onPin: (String) -> Void
    let onKeepAdding: () -> Void
    let onStopAdding: () -> Void
    let onBack: () -> Void

    @State private var asksToStop = false

    var body: some View {
        NewPinStage(
            title: title, text: text, isSecondTime: pin.isSecondTime, isSaving: pin.isSaving, problem: pin.problem,
            onPin: onPin
        )
        .navigationTitle(pin.isNewPerson ? String(localized: "profiles.menu_add").titleStyled : "")
        .navigationBarTitleDisplayMode(.inline)
        .profileBack(isDisabled: pin.isSaving, action: onBack)
        .onChange(of: pin.asksToStop, initial: true) { _, asks in asksToStop = asks }
        .alert(String(localized: .profilesStopTitle(pin.firstName)).titleStyled, isPresented: $asksToStop) {
            Button(String(localized: "profiles.stop_keep").titleStyled, role: .cancel, action: onKeepAdding)
            Button(String(localized: "profiles.stop_confirm").titleStyled, role: .destructive, action: onStopAdding)
        } message: {
            Text(String(localized: .profilesStopText(pin.firstName, DeviceNoun.current)))
        }
    }

    private var title: String {
        pin.isNewPerson && !pin.firstName.isEmpty
            ? String(localized: .profilesNewPinWelcome(pin.firstName)) : String(localized: "profiles.new_pin_title")
    }

    private var text: String {
        pin.isNewPerson && !pin.firstName.isEmpty
            ? String(localized: "profiles.new_pin_welcome_text") : String(localized: "profiles.new_pin_text")
    }
}

/// Choosing a PIN: the first time under the given words, the second to be sure.
struct NewPinStage: View {
    let title: String
    let text: String
    let isSecondTime: Bool
    let isSaving: Bool
    let problem: NewPinProblemValue?
    let onPin: (String) -> Void

    var body: some View {
        ProfileStage {
            PinView(
                step: isSecondTime ? "again" : "new", problem: problem.map { AnyHashable($0) },
                problemText: problem?.text, isBusy: isSaving, onPin: onPin
            ) {
                PinTitle(
                    title: isSecondTime ? String(localized: "profiles.new_pin_again_title") : title,
                    text: isSecondTime ? String(localized: "profiles.new_pin_again_text") : text
                )
            }
        }
    }
}

#Preview("Who's listening") {
    NavigationStack {
        PeopleView(
            people: PeopleValue(
                faces: [
                    ProfileFaceValue(id: "a", name: "Ines Varga", firstName: "Ines", userId: "a"),
                    ProfileFaceValue(id: "b", name: "Theo Marsh", firstName: "Theo", userId: "b", needsSignIn: true)
                ],
                offersNewAccount: true
            ),
            actions: PeopleActions()
        )
    }
}

#Preview("Enter PIN") {
    NavigationStack {
        EnterPinView(
            pin: EnterPinValue(face: ProfileFaceValue(id: "a", name: "Ines Varga", firstName: "Ines", userId: "a")),
            onPin: { _ in }, onForgot: {}, onTryAgain: {}, onBack: {}
        )
    }
}
