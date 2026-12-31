import SwiftUI
@preconcurrency import Shared

extension View {
    /// Asks before signing out, then does it. On a shared device it says whose library goes, that the others stay, and
    /// that switching may be what they meant. It asks once more when the server doesn't have every change.
    func signOutConfirmation(isPresented: Binding<Bool>) -> some View {
        modifier(SignOutConfirmation(isPresented: isPresented))
    }
}

private struct SignOutConfirmation: ViewModifier {
    @Binding var isPresented: Bool

    @Environment(CurrentUserObserver.self) private var currentUser: CurrentUserObserver?
    /// The sign-out it started. A page may hold several of these questions, and only that one goes on asking.
    @State private var signingOut: SignOutObserver?

    func body(content: Content) -> some View {
        let isShared = IosProfiles.shared.screens.isShared
        content
            .disabled(signingOut?.isBusy ?? false)
            .overlay { if signingOut?.isBusy ?? false { ProgressView() } }
            .confirmationDialog(
                isShared ? sharedTitle : String(localized: "settings.sign_out_confirm_title").titleStyled,
                isPresented: $isPresented,
                titleVisibility: .visible
            ) {
                Button(String(localized: "common.sign_out").titleStyled, role: .destructive, action: signOut)
                if isShared {
                    Button(String(localized: "profiles.sign_out_switch").titleStyled) {
                        IosProfiles.shared.screens.switchProfile()
                    }
                }
                Button(String(localized: "common.cancel"), role: .cancel) {}
            } message: {
                Text(
                    isShared
                        ? String(localized: .profilesSignOutText(DeviceNoun.current))
                        : String(localized: "settings.are_you_sure_you_want")
                )
            }
            .asksAboutUnsentChanges(signingOut)
    }

    private var sharedTitle: String {
        let name = currentUser?.user.map { ProfileFaceValue($0).questionName } ?? ""
        return String(localized: .profilesSignOutTitle(name)).titleStyled
    }

    private func signOut() {
        let signingOut = SignOutObserver(KoinHelper.shared.getSigningOut())
        self.signingOut = signingOut
        signingOut.start()
    }
}
