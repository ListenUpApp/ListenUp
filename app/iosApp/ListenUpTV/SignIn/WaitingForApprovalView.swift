import SwiftUI
@preconcurrency import Shared

/// An account that an administrator has yet to let in.
struct WaitingForApprovalView: View {
    @State private var wrapper: PendingApprovalViewModelWrapper

    init(userId: String, email: String) {
        _wrapper = State(initialValue: PendingApprovalViewModelWrapper(
            viewModel: KoinHelper.shared.getPendingApprovalViewModel(userId: userId, email: email)
        ))
    }

    var body: some View {
        switch wrapper.phase {
        case .waiting:
            MessageView(
                title: String(localized: "setup.awaiting_approval_title").titleStyled,
                text: String(localized: "auth.pending_approval_message")
            ) {
                Button(String(localized: "auth.check_status").titleStyled) { wrapper.checkStatus() }
                Button(String(localized: "setup.cancel_registration").titleStyled) { wrapper.cancel() }
            }
        case .approved:
            MessageView(
                title: String(localized: "setup.approved_title"),
                text: String(localized: "auth.sign_in_to_access_your")
            ) {
                Button(String(localized: "auth.sign_in").titleStyled) { wrapper.acknowledge() }
            }
        case .denied(let message):
            MessageView(title: String(localized: "auth.waiting_for_approval").titleStyled, text: message) {
                Button(String(localized: "setup.back_to_sign_in").titleStyled) { wrapper.cancel() }
            }
        }
    }
}
