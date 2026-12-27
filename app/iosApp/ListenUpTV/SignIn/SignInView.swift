import SwiftUI
@preconcurrency import Shared

/// Signing in: with a phone, or with a password from there.
struct SignInView: View {
    let welcome: WelcomeHold
    /// Whether somebody has just been signed in.
    let isInLibrary: Bool

    @State private var observer = DeviceCodeObserver(
        viewModel: KoinHelper.shared.getDeviceCodeViewModel(hasOthers: false)
    )
    @State private var isTypingPassword = false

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
        case .notSupported:
            PasswordView(serverName: observer.serverName, onSignedIn: signedInByPassword)
        default:
            NavigationStack {
                CodeView(observer: observer) { isTypingPassword = true }
                    .navigationDestination(isPresented: $isTypingPassword) {
                        PasswordView(serverName: observer.serverName, onSignedIn: signedInByPassword)
                    }
            }
        }
    }

    /// They typed their own name: nobody needs telling who it was.
    private func signedInByPassword() { welcome.isCodeOnScreen = false }
}
