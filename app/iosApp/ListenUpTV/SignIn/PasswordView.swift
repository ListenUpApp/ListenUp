import SwiftUI
@preconcurrency import Shared

/// Signing in with an address and a password, on the system's keyboard. A nearby iPhone offers to type.
struct PasswordView: View {
    let serverName: String?
    var offersOtherServer = true
    let onSignedIn: () -> Void

    @State private var viewModel = LoginViewModelWrapper(viewModel: KoinHelper.shared.getLoginViewModel())
    @State private var email = ""
    @State private var password = ""

    var body: some View {
        VStack(spacing: 28) {
            Text(String(localized: "auth.sign_in").titleStyled)
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            if let serverName {
                Text(String(localized: .deviceSignInTvServer(serverName))).foregroundStyle(.secondary)
            }
            TextField(String(localized: "common.email"), text: $email)
                .keyboardType(.emailAddress)
                .textContentType(.username)
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
            problem(viewModel.emailError)
            SecureField(String(localized: "auth.password_label"), text: $password)
                .textContentType(.password)
                .onSubmit(signIn)
            problem(viewModel.passwordError)
            problem(viewModel.generalError)
            HStack(spacing: 32) {
                Button(action: signIn) {
                    if viewModel.isLoading {
                        ProgressView()
                    } else {
                        Text(String(localized: "auth.sign_in").titleStyled)
                    }
                }
                .disabled(!isReady)
                if offersOtherServer { ChangeServerButton() }
            }
        }
        .frame(maxWidth: 1080)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onChange(of: viewModel.isSuccess) { _, isSuccess in if isSuccess { onSignedIn() } }
    }

    private var isReady: Bool { !email.isEmpty && !password.isEmpty && !viewModel.isLoading }

    private func signIn() {
        if isReady { viewModel.login(email: email, password: password) }
    }

    @ViewBuilder
    private func problem(_ text: String?) -> some View {
        if let text { Text(text).foregroundStyle(.red) }
    }
}
