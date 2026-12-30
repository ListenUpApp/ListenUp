import SwiftUI
@preconcurrency import Shared

/// Someone's account password, which a new PIN follows. Offline only waiting helps: the field comes back by itself.
struct EnterPasswordView: View {
    let password: EnterPasswordValue
    /// What the way back is called, where it doesn't lead to the PIN or the profiles.
    var backTitle: String?
    let onPassword: (String) -> Void
    let onBack: () -> Void

    @State private var typed = ""

    var body: some View {
        VStack(spacing: 28) {
            FaceView(face: password.face, size: 160)
            Text((password.isOnline ? password.title : password.offlineTitle).titleStyled)
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            if password.isOnline {
                Text(password.texts[0])
                SecureField(String(localized: "profiles.password_label"), text: $typed)
                    .textContentType(.password)
                    .onSubmit(submit)
                if let problem = password.problem { Text(problem.text).foregroundStyle(.red) }
            } else {
                ForEach(password.offlineTexts, id: \.self) { Text($0) }
            }
            HStack(spacing: 32) {
                if password.isOnline {
                    // Not disabled while it checks, which would send the focus to the way back: `submit` ignores the press.
                    Button(action: submit) {
                        if password.isChecking { ProgressView() } else { Text(String(localized: "common.continue")) }
                    }
                    .disabled(typed.isEmpty)
                    .accessibilityLabel(String(localized: "common.continue"))
                    .accessibilityValue(
                        password.isChecking ? String(localized: "common.accessibility_loading") : ""
                    )
                }
                // Back from a forgotten PIN steps to the PIN itself, which is as good a place to start again.
                Button((backTitle ?? password.backTitle).titleStyled, action: onBack).disabled(password.isChecking)
            }
            if password.isOnline {
                ForEach(password.texts.dropFirst(), id: \.self) { Text($0).foregroundStyle(.secondary) }
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: 1080)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onExitCommand(perform: onBack)
        .onChange(of: password.problem) { _, problem in if let problem { VoiceOverAnnouncement.post(problem.text) } }
    }

    private func submit() {
        if !typed.isEmpty, !password.isChecking { onPassword(typed) }
    }
}

/// The new person has signed in, but whether they have a PIN couldn't be found out.
struct FinishSignInView: View {
    let isOffline: Bool
    let onTryAgain: () -> Void
    let onBack: () -> Void

    var body: some View {
        MessageView(
            title: String(localized: "profiles.add_finish_title").titleStyled,
            text: isOffline
                ? String(localized: "profiles.add_finish_offline") : String(localized: "profiles.add_finish_text")
        ) {
            Button(String(localized: "profiles.try_again").titleStyled, action: onTryAgain)
            Button(String(localized: "profiles.back_to_list").titleStyled, action: onBack)
        }
        .onExitCommand(perform: onBack)
    }
}

/// Someone new signing in on a television others already use.
struct JoinView: View {
    let onSignedIn: () -> Void
    let onBack: () -> Void

    @State private var auth = AuthStateObserver()
    @State private var welcome = WelcomeHold()
    /// Tells `ProfileHost` when these screens are gone: the graph they read closes then, or becomes a library.
    @State private var screens = ProfileHost.shared.openScreens()

    var body: some View {
        content
            .onAppear { KoinHelper.shared.getSignInDecision().start() }
            .onDisappear { screens.wentAway() }
            .onChange(of: place, initial: true) { _, place in if place == .library { onSignedIn() } }
    }

    private var place: Place { Place(auth.state, isWelcoming: welcome.isCodeOnScreen) }

    @ViewBuilder
    private var content: some View {
        switch place {
        case .opening, .library: OpeningLibraryView(face: nil).onExitCommand(perform: onBack)
        case .server: SelectServerView(onBack: onBack)
        case .serverNotSetUp: ServerNotSetUpView(onBack: onBack)
        case .signIn:
            SignInView(welcome: welcome, isInLibrary: auth.state.isInLibrary, isJoining: true, onBack: onBack)
        // They can't stay without an account that works, and nobody should wait here in front of others' libraries.
        case .waitingForApproval:
            MessageView(
                title: String(localized: "profiles.add_waiting_title").titleStyled,
                text: String(localized: "profiles.add_waiting_text")
            ) {
                Button(String(localized: "profiles.back_to_list").titleStyled, action: onBack)
            }
            .onExitCommand(perform: onBack)
        }
    }
}
