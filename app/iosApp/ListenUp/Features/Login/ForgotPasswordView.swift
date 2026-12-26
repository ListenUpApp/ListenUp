import SwiftUI
import Shared

/// The forgot-password flow: request a reset, wait for an admin, then complete with the
/// out-of-band code the admin conveys.
///
/// Renders through the shared `AuthScaffold` like every other auth screen, one arm per
/// `ForgotPasswordPhase`. The manual **Check Status** button on the awaiting arm is the
/// never-stranded fallback beside the automatic stream/poll watch, exactly as
/// `PendingApprovalView` does for registration. The shared ViewModel resumes an in-flight
/// request across launches on its own — this view never has to.
struct ForgotPasswordView: View {
    /// Where these screens were opened from, which is where they lead back to.
    enum Way {
        /// The sign-in screen, which nobody has filled in yet.
        case toSignIn
        /// Whoever has `email` is choosing a new PIN: the new password takes them on by itself.
        case toNewPin(email: String, onReset: () -> Void, onBack: () -> Void)
    }

    var way = Way.toSignIn

    // MARK: - Environment

    @Environment(\.navigateBack) private var navigateBack

    // MARK: - State

    @State private var email = ""
    @State private var code = ""
    @State private var newPassword = ""
    /// Locally hides retained wrong-code feedback once the user edits the code — the ViewModel
    /// deliberately keeps it (mirrors the Compose screen's `errorDismissed`). Re-arms on each
    /// phase change carrying fresh feedback because `onChange(of: observer.phase)` resets it.
    @State private var codeErrorDismissed = false

    // MARK: - Body

    var body: some View {
        WithObserver {
            ForgotPasswordObserver(viewModel: $0.makeForgotPasswordViewModel())
        } content: { observer in
            AuthScaffold {
                phaseContent(observer)
            } footer: {
                phaseFooter(observer)
            }
            .onChange(of: observer.phase, initial: true) { _, phase in
                codeErrorDismissed = false
                if phase == .complete, case .toNewPin(_, let onReset, _) = way { onReset() }
            }
        }
        .modifier(WayBack(way: way))
    }

    /// Their account's address, when it isn't a question.
    private var knownEmail: String? {
        if case .toNewPin(let email, _, _) = way, !email.isEmpty { email } else { nil }
    }

    private var requestedEmail: String { knownEmail ?? email.trimmingCharacters(in: .whitespaces) }

    private var backLabel: String {
        if case .toNewPin = way { String(localized: "common.back") } else { String(localized: "setup.back_to_sign_in") }
    }

    private func goBack() {
        if case .toNewPin(_, _, let onBack) = way { onBack() } else { navigateBack() }
    }

    // MARK: - Phase content

    @ViewBuilder
    private func phaseContent(_ observer: ForgotPasswordObserver) -> some View {
        switch observer.phase {
        case .enterEmail:
            VStack(alignment: .leading, spacing: 20) {
                AuthIntro(
                    title: String(localized: "auth.forgot_password_title"),
                    subtitle: String(localized: "auth.forgot_password_explainer")
                )
                if let knownEmail {
                    Text(String(localized: .authForgotPasswordAccount(knownEmail)))
                        .fixedSize(horizontal: false, vertical: true)
                } else {
                    AuthFieldGroup {
                        AppTextField(
                            placeholder: String(localized: "common.email"),
                            text: $email,
                            entry: .email,
                            icon: "envelope"
                        )
                    }
                }
                ForgotPasswordHowItWorks(steps: [
                    String(localized: "auth.forgot_password_step_request"),
                    String(localized: "auth.forgot_password_step_code"),
                    String(localized: "auth.forgot_password_step_finish"),
                ])
            }
        case .submitting:
            VStack(spacing: 20) {
                AuthIntro(title: String(localized: "auth.forgot_password_title"))
                ProgressView()
                    .controlSize(.large)
                    .frame(maxWidth: .infinity)
            }
        case .awaitingApproval(let ticketId):
            awaitingContent(ticketId: ticketId)
        case .enterCode(let attemptsRemaining, let error, _):
            enterCodeContent(attemptsRemaining: attemptsRemaining, error: error)
        case .denied:
            terminalContent(subtitle: String(localized: "auth.forgot_password_denied"), success: false)
        case .complete:
            if case .toNewPin = way {
                ProgressView().controlSize(.large).frame(maxWidth: .infinity)
            } else {
                terminalContent(subtitle: String(localized: "auth.forgot_password_complete"), success: true)
            }
        case .error(let message):
            AuthIntro(
                title: String(localized: "common.something_went_wrong"),
                subtitle: message
            ) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .scaledFont(size: 44, relativeTo: .largeTitle)
                    .foregroundStyle(Color.luWarning)
                    .accessibilityHidden(true)
            }
        }
    }

    private func enterCodeContent(attemptsRemaining: Int?, error: String?) -> some View {
        let displayedError = codeErrorDismissed ? nil : error
        return VStack(alignment: .leading, spacing: 20) {
            AuthIntro(
                title: String(localized: "auth.forgot_password_title"),
                subtitle: String(localized: "auth.forgot_password_enter_code")
            )
            ReadableCodeField(
                code: codeBinding, label: String(localized: "invite.enter_code"), isError: displayedError != nil,
                offersCodesFromMessages: true
            )
            if let displayedError {
                Text(displayedError)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.red)
                    .frame(maxWidth: .infinity)
            }
            AuthFieldGroup {
                AppTextField(
                    placeholder: String(localized: "auth.password_label"),
                    text: $newPassword,
                    entry: .newPassword,
                    kind: .secure
                )
            }
            Text(String(localized: "auth.forgot_password_reveal_hint"))
                .font(.caption)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            ForgotPasswordAttempts(remaining: attemptsRemaining)
        }
    }

    private func terminalContent(subtitle: String, success: Bool) -> some View {
        AuthIntro(
            title: String(localized: "auth.forgot_password_title"),
            subtitle: subtitle
        ) {
            ForgotPasswordMark(symbol: success ? "checkmark" : "xmark", tone: success ? .good : .bad)
        }
    }

    /// Waiting for a person. No admin is named — several may hold the role, and this is the one
    /// state a request for an unrecognised address also reaches, so a name here would tell a
    /// stranger whether an account exists.
    private func awaitingContent(ticketId: String) -> some View {
        VStack(alignment: .leading, spacing: 18) {
            AuthIntro(
                title: String(localized: "auth.forgot_password_title"),
                subtitle: String(localized: "auth.forgot_password_awaiting")
            ) {
                ForgotPasswordMark(symbol: "clock")
            }
            // The raw ticket id is `<uuid>.<issuedAtMs>.<sig>` — an internal blob. Show only the
            // first UUID segment as the human-scale reference; enough to quote to an admin.
            Text(String(localized: .authForgotPasswordTicket(ticketReference(ticketId))))
                .font(.caption)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .padding(.horizontal, Spacing.s)
                .padding(.vertical, Spacing.xs)
                .background(.background.secondary, in: .capsule)
                .frame(maxWidth: .infinity)

            ForgotPasswordTimeline(activeStep: 1)

            HStack(alignment: .firstTextBaseline, spacing: 9) {
                Image(systemName: "info.circle")
                    .font(.footnote)
                Text(String(localized: "auth.forgot_password_survives"))
                    .font(.footnote)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .foregroundStyle(.secondary)

            autoCheckRow
        }
    }

    private var autoCheckRow: some View {
        HStack(spacing: 8) {
            Image(systemName: "arrow.clockwise")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
            Text(String(localized: "auth.checking_automatically"))
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: - Phase footer

    @ViewBuilder
    private func phaseFooter(_ observer: ForgotPasswordObserver) -> some View {
        switch observer.phase {
        case .enterEmail:
            Button {
                observer.requestReset(email: requestedEmail)
            } label: {
                ActionLabel(title: String(localized: "auth.forgot_password_send_request"))
            }
            .prominentAction()
            .disabled(requestedEmail.isEmpty)
        case .submitting:
            EmptyView()
        case .awaitingApproval:
            Button {
                observer.checkStatus()
            } label: {
                ActionLabel(title: String(localized: "auth.check_status"))
            }
            .prominentAction()
        case .enterCode(_, _, let isCompleting):
            Button {
                observer.completeReset(code: code, newPassword: newPassword)
            } label: {
                ActionLabel(title: String(localized: "common.continue"), isBusy: isCompleting)
            }
            .prominentAction()
            .disabled(code.isEmpty || newPassword.isEmpty || isCompleting)
        case .denied:
            VStack(spacing: 12) {
                Button {
                    observer.retryRequest()
                } label: {
                    ActionLabel(title: String(localized: "auth.forgot_password_retry"))
                }
                .prominentAction()
                Button(backLabel, action: goBack)
                    .font(.subheadline)
            }
        case .complete:
            if case .toSignIn = way {
                Button(action: goBack) { ActionLabel(title: backLabel) }.prominentAction()
            }
        case .error:
            Button(action: goBack) {
                ActionLabel(title: String(localized: "common.try_again"))
            }
            .prominentAction()
        }
    }

    /// The short, quotable form of the signed ticket id — matching what the Compose screen shows.
    private func ticketReference(_ ticketId: String) -> String {
        String(ticketId.prefix(while: { $0 != "." && $0 != "-" })).uppercased()
    }

    /// Editing the code hides any retained wrong-code feedback until the next submit outcome.
    private var codeBinding: Binding<String> {
        Binding(
            get: { code },
            set: { newValue in
                code = newValue
                codeErrorDismissed = true
            }
        )
    }
}

/// The way back to the PIN. The sign-in's own navigation has one already.
private struct WayBack: ViewModifier {
    let way: ForgotPasswordView.Way

    func body(content: Content) -> some View {
        if case .toNewPin(_, _, let onBack) = way { content.profileBack(action: onBack) } else { content }
    }
}

#Preview("Forgot password") {
    NavigationStack { ForgotPasswordView() }
}
