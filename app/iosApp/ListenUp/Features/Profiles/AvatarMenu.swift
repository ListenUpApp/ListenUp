import SwiftUI
@preconcurrency import Shared

/// The listener's face at the top of Home, Library and Discover: their profile, the other people on this device, and
/// signing out.
struct AvatarMenu: View {
    @Environment(CurrentUserObserver.self) private var currentUser
    @Environment(PinSetupObserver.self) private var pin: PinSetupObserver?
    @Environment(\.openOwnProfile) private var openOwnProfile
    @Environment(\.presentShellCover) private var presentShellCover
    @Environment(\.dependencies) private var dependencies
    @State private var isConfirmingSignOut = false

    var body: some View {
        Menu {
            Button(String(localized: "common.profile"), systemImage: "person.crop.circle", action: openOwnProfile)
            if pin.map({ $0.offer != .nothing }) ?? false { people }
            Divider()
            Button(
                String(localized: "common.sign_out").titleStyled,
                systemImage: "rectangle.portrait.and.arrow.right", role: .destructive
            ) { isConfirmingSignOut = true }
        } label: {
            UserAvatarView(user: currentUser.user, size: 32)
        }
        .buttonStyle(.plain)
        // The avatar alone reads as initials.
        .accessibilityLabel(String(localized: "common.profile"))
        .signOutConfirmation(isPresented: $isConfirmingSignOut)
    }

    @ViewBuilder
    private var people: some View {
        if IosProfiles.shared.screens.isShared {
            Button { IosProfiles.shared.screens.switchProfile() } label: {
                Label {
                    Text(String(localized: "profiles.menu_switch").titleStyled + "…")
                    if dependencies.playerObserver.currentBookId != nil {
                        Text(String(localized: "profiles.menu_switch_playing"))
                    }
                } icon: {
                    Image(systemName: "person.2")
                }
            }
        } else {
            Button(String(localized: "profiles.menu_add").titleStyled + "…", systemImage: "person.badge.plus") {
                if let user = currentUser.user { presentShellCover(.addProfile(ProfileFaceValue(user))) }
            }
        }
    }
}

extension ProfileFaceValue {
    /// The listener whose library is open.
    init(_ user: User) {
        let name = user.displayName
        let first = user.firstName.flatMap { $0.isEmpty ? nil : $0 } ?? String(name.prefix { !$0.isWhitespace })
        self.init(id: user.idString, name: name, firstName: first, userId: user.idString)
    }
}

extension EnvironmentValues {
    /// Opens the listener's own profile on the tab in front. Provided by `MainTabView`.
    @Entry var openOwnProfile: () -> Void = {}
}
