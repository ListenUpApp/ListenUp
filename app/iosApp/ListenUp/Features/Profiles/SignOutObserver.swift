import SwiftUI
@preconcurrency import Shared

/// Follows one shared `SignOut`: whether it is at work, and whether it asks before it loses something.
@Observable
final class SignOutObserver {
    private(set) var isBusy = false
    private(set) var isAsking = false

    private let signOut: SignOut
    private let bridge = FlowBridge()

    init(_ signOut: SignOut) {
        self.signOut = signOut
        bridge.bind(signOut.step) { [weak self] step in self?.show(step) }
    }

    private func show(_ step: any SignOutStep) {
        isBusy = step.isBusy
        isAsking = step.isQuestion && !step.isBusy
    }

    func start() { signOut.start() }
    func goAhead() { signOut.goAhead() }
    func cancel() { signOut.cancel() }
}

extension View {
    /// Asks whether to lose the changes the server hasn't got, once `signingOut` couldn't send them.
    func asksAboutUnsentChanges(_ signingOut: SignOutObserver?) -> some View {
        alert(
            String(localized: "common.sign_out_unsent_title").titleStyled,
            // The buttons answer. Whatever else closes it means Cancel, which does nothing after "Sign out anyway".
            isPresented: Binding { signingOut?.isAsking ?? false } set: { isShown in
                if !isShown { Task { signingOut?.cancel() } }
            }
        ) {
            Button(String(localized: "common.sign_out_unsent_confirm").titleStyled, role: .destructive) {
                signingOut?.goAhead()
            }
            Button(String(localized: "common.cancel"), role: .cancel) { signingOut?.cancel() }
        } message: {
            Text(String(localized: "common.sign_out_unsent_text"))
        }
    }
}
