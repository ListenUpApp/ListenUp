import SwiftUI
@preconcurrency import Shared

/// Signing in: with a phone, or with a password from there.
struct SignInView: View {
    let welcome: WelcomeHold
    /// Whether somebody has just been signed in.
    let isInLibrary: Bool
    /// Whether this is someone new on a television others already use.
    let isJoining: Bool
    /// False over an open library, which belongs to its server.
    let offersOtherServer: Bool
    /// The way back to the others who use this television, if there are any.
    let onBack: (() -> Void)?

    @State private var observer: DeviceCodeObserver
    @State private var isTypingPassword = false

    init(
        welcome: WelcomeHold, isInLibrary: Bool, isJoining: Bool = false, offersOtherServer: Bool = true,
        onBack: (() -> Void)? = nil
    ) {
        self.welcome = welcome
        self.isInLibrary = isInLibrary
        self.isJoining = isJoining
        self.offersOtherServer = offersOtherServer
        self.onBack = onBack
        _observer = State(initialValue: DeviceCodeObserver(
            viewModel: KoinHelper.shared.getDeviceCodeViewModel(hasOthers: isJoining)
        ))
    }

    /// How long a sign-in may go without a name to greet: a stored one that could be read after all has none.
    private static let unexplainedLimit: Duration = .seconds(2)
    private static let greeting: Duration = .seconds(2)

    var body: some View {
        content
            .task { await observer.readServerName() }
            .onAppear { welcome.isCodeOnScreen = true }
            .onDisappear { welcome.isCodeOnScreen = false }
            .task(id: Leaving(isInLibrary: isInLibrary, isGreeting: isGreeting)) {
                guard isInLibrary else { return }
                try? await Task.sleep(for: isGreeting ? Self.greeting : Self.unexplainedLimit)
                if !Task.isCancelled { welcome.isCodeOnScreen = false }
            }
    }

    private struct Leaving: Equatable {
        let isInLibrary: Bool
        let isGreeting: Bool
    }

    private var isGreeting: Bool {
        if case .signedIn = observer.page { true } else { false }
    }

    @ViewBuilder
    private var content: some View {
        switch observer.page {
        case .signedIn(let firstName):
            Text(String(localized: .deviceSignInTvWelcome(firstName)))
                .font(.title.bold())
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .focusable()
        case .notSupported:
            passwordView.onExitCommand(perform: onBack)
        default:
            NavigationStack {
                CodeView(observer: observer, isJoining: isJoining, offersOtherServer: offersOtherServer) {
                    isTypingPassword = true
                }
                .onExitCommand(perform: onBack)
                .navigationDestination(isPresented: $isTypingPassword) { passwordView }
            }
        }
    }

    private var passwordView: some View {
        PasswordView(
            serverName: observer.serverName, offersOtherServer: offersOtherServer, onSignedIn: signedInByPassword
        )
    }

    /// They typed their own name: nobody needs telling who it was.
    private func signedInByPassword() { welcome.isCodeOnScreen = false }
}
