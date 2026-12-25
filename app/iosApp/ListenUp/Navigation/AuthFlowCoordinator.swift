import SwiftUI
@preconcurrency import Shared

/// Coordinates the auth flow: Login ↔ Register ↔ Forgot password. On success the KMP layer
/// moves `AuthState` to `.authenticated`, which transitions the app — no success callback.
struct AuthFlowCoordinator: View {
    let openRegistration: Bool
    /// Set for someone joining a device others already use.
    let joining: JoiningDevice?

    /// Keeps a stored sign-in from taking this flow's place until its task is cancelled. A seam for tests.
    let holdStoredSignIn: () async -> Void

    @State private var showingRegister: Bool
    @State private var showingForgotPassword = false
    @State private var loginFormInUse = false

    init(
        openRegistration: Bool,
        joining: JoiningDevice? = nil,
        holdStoredSignIn: @escaping () async -> Void = {
            try? await KoinHelper.shared.getSignInDecision().holdWhileSigningIn()
        }
    ) {
        self.openRegistration = openRegistration
        self.joining = joining
        self.holdStoredSignIn = holdStoredSignIn
        _showingRegister = State(initialValue: joining?.startsWithNewAccount == true && openRegistration)
    }

    /// Whether the listener is signing in by hand: typing here, or on any of the screens that open from it.
    private var isSigningIn: Bool { loginFormInUse || showingRegister || showingForgotPassword }

    var body: some View {
        NavigationStack {
            LoginView(openRegistration: openRegistration, joining: joining, isInUse: $loginFormInUse)
                .navigationDestination(isPresented: $showingRegister) {
                    RegisterView()
                }
                .navigationDestination(isPresented: $showingForgotPassword) {
                    ForgotPasswordView()
                }
                .environment(\.navigateToRegister) { showingRegister = true }
                .environment(\.navigateToForgotPassword) { showingForgotPassword = true }
                .environment(\.navigateBack) {
                    showingRegister = false
                    showingForgotPassword = false
                }
        }
        // This flow can be standing in for a stored sign-in that couldn't be read. That one must not replace it while
        // the listener is signing in by hand; the hold ends with the task.
        .task(id: isSigningIn) {
            if isSigningIn { await holdStoredSignIn() }
        }
    }
}

// MARK: - Navigation environment keys

extension EnvironmentValues {
    @Entry var navigateToRegister: () -> Void = {}
    @Entry var navigateToForgotPassword: () -> Void = {}
    @Entry var navigateBack: () -> Void = {}
}
