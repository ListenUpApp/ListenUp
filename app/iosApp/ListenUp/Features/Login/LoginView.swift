import SwiftUI
@preconcurrency import Shared

/// Login screen with brand styling.
///
/// Navigation is handled by AuthState changes:
/// - On success: AuthState → .authenticated → App shows MainView
/// - Register: Environment action → AuthFlowCoordinator handles it
/// - Change server: Calls disconnectFromServer → AuthState → .needsServerUrl
///
/// No callbacks. State drives everything.
struct LoginView: View {

    // MARK: - Configuration

    let openRegistration: Bool

    /// Set for someone joining a device others already use: Cancel takes them back to the others, in place of Servers.
    let joining: JoiningDevice?

    /// Whether the listener has typed anything or is entering an invite code.
    @Binding var isInUse: Bool

    // MARK: - Environment

    @Environment(\.navigateToRegister) private var navigateToRegister
    @Environment(\.navigateToForgotPassword) private var navigateToForgotPassword
    @Environment(\.dependencies) private var dependencies

    // MARK: - State

    @State private var viewModel: LoginViewModelWrapper
    @State private var email = ""
    @State private var password = ""
    @State private var showingClaimInvite = false
    @State private var changeServerError: String?
    @FocusState private var focusedField: LoginFocusField?

    // MARK: - Initialization

    init(openRegistration: Bool = false, joining: JoiningDevice? = nil, isInUse: Binding<Bool> = .constant(false)) {
        self.openRegistration = openRegistration
        self.joining = joining
        _isInUse = isInUse
        // ViewModel initialized immediately, not in onAppear
        // Uses Dependencies.shared since @Environment isn't available in init
        _viewModel = State(initialValue: LoginViewModelWrapper(
            viewModel: Dependencies.shared.makeLoginViewModel()
        ))
        #if DEBUG
        // The store-screenshot UI test (ListenUpScreenshots) hands the rig account over in the launch
        // environment: XCUITest echoes every typed character into its log, and the password must not land there.
        let environment = ProcessInfo.processInfo.environment
        _email = State(initialValue: environment["LISTENUP_SCREENSHOTS_EMAIL"] ?? "")
        _password = State(initialValue: environment["LISTENUP_SCREENSHOTS_PASSWORD"] ?? "")
        #endif
    }

    // MARK: - Body

    var body: some View {
        AuthScaffold(
            deep: true,
            leadingAction: joining.map { AuthNav(label: String(localized: "common.cancel"), action: $0.onCancel) }
                ?? AuthNav(label: String(localized: "connect.servers")) { changeServer() }
        ) {
            AuthIntro(title: joining?.title ?? String(localized: "auth.sign_in"), subtitle: joining?.subtitle)

            // serverSubtitle omitted: ServerConfig has no synchronous currentServerHost
            // accessor (only async getServerUrl/getActiveUrl). Pending a follow-up to
            // wire async host display.

            if let error = changeServerError ?? viewModel.generalError {
                ErrorBanner(message: error)
            }
            fields
        } footer: {
            signInButton
            footerLinks
        }
        .onChange(of: !email.isEmpty || !password.isEmpty || showingClaimInvite, initial: true) { _, inUse in
            isInUse = inUse
        }
    }

    // MARK: - Private views

    private var fields: some View {
        AuthFieldGroup {
            AppTextField(
                placeholder: String(localized: "common.email"),
                text: $email,
                entry: .email,
                icon: "envelope",
                error: viewModel.emailError,
                isLast: false,
                submitLabel: LoginFocusField.email.submitLabel(last: .go),
                onSubmit: { advance(from: .email) }
            )
            .focused($focusedField, equals: .email)
            AppTextField(
                placeholder: String(localized: "auth.password_label"),
                text: $password,
                entry: .password,
                kind: .secure,
                error: viewModel.passwordError,
                submitLabel: LoginFocusField.password.submitLabel(last: .go),
                onSubmit: { advance(from: .password) }
            )
            .focused($focusedField, equals: .password)
        }
    }

    /// Return moves Email → Password; Return in Password signs in, the same as the button.
    private func advance(from field: LoginFocusField) {
        FormFocus.advance(from: field, focus: $focusedField) {
            if canSignIn { signIn() }
        }
    }

    private var canSignIn: Bool { !email.isEmpty && !password.isEmpty && !viewModel.isLoading }

    /// Nothing has been forgotten when this fails, so the listener can simply try again.
    private func changeServer() {
        changeServerError = nil
        Task {
            do {
                try await dependencies.serverConfig.disconnectFromServer()
            } catch {
                Log.error("Change server failed", error: error)
                changeServerError = String(localized: "auth.change_server_failed")
            }
        }
    }

    private func signIn() {
        changeServerError = nil
        viewModel.login(email: email, password: password)
    }

    private var signInButton: some View {
        Button {
            signIn()
        } label: {
            ActionLabel(title: String(localized: "auth.sign_in"), isBusy: viewModel.isLoading)
        }
        .prominentAction()
        .disabled(viewModel.isLoading || email.isEmpty || password.isEmpty)
    }

    @ViewBuilder
    private var footerLinks: some View {
        Button(String(localized: "auth.forgot_password")) { navigateToForgotPassword() }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.listenUpOrange)
            .buttonStyle(.plain)
        if openRegistration {
            HStack(spacing: 4) {
                Text(String(localized: "auth.dont_have_account"))
                    .foregroundStyle(.secondary)
                Button(String(localized: "auth.sign_up")) { navigateToRegister() }
                    .fontWeight(.semibold)
                    .foregroundStyle(Color.listenUpOrange)
                    .buttonStyle(.plain)
            }
            .font(.subheadline)
        }
        HStack(spacing: 4) {
            Text(String(localized: "invite.have_invite_prompt"))
                .foregroundStyle(.secondary)
            Button(String(localized: "invite.enter_code")) { showingClaimInvite = true }
                .fontWeight(.semibold)
                .foregroundStyle(Color.listenUpOrange)
                .buttonStyle(.plain)
        }
        .font(.subheadline)
        .sheet(isPresented: $showingClaimInvite) {
            ClaimInviteView(onDismiss: { showingClaimInvite = false })
        }
    }
}

// MARK: - Previews

#Preview("Login") {
    LoginView(openRegistration: true)
}

#Preview("Login - No Registration") {
    LoginView(openRegistration: false)
}
