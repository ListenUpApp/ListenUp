import SwiftUI
@preconcurrency import Shared

/// Someone new signing in on a device others already use: the ordinary sign-in, with a way back to the others.
struct JoinDeviceView: View {
    /// The first name of whoever stays; empty when it isn't known.
    let staying: String
    let startsWithNewAccount: Bool
    let onSignedIn: () -> Void
    let onBack: () -> Void

    @State private var auth = AuthStateObserver()
    /// Tells `ProfileHost` when these screens are gone: the graph they read closes then, or becomes a library.
    @State private var screens = ProfileHost.shared.openScreens()

    var body: some View {
        content
            .onAppear { KoinHelper.shared.getSignInDecision().start() }
            .onDisappear { screens.wentAway() }
            .onChange(of: auth.state, initial: true) { _, state in
                if state == .authenticated { onSignedIn() }
            }
    }

    @ViewBuilder
    private var content: some View {
        switch auth.state {
        case .initializing, .checkingServer, .authenticated, .sessionLapsed:
            OpeningView(face: nil)
        case .needsServerUrl:
            ServerFlowCoordinator().safeAreaInset(edge: .bottom) { backToList }
        case .needsSetup:
            NavigationStack { SetupView(canChangeServer: false) }.safeAreaInset(edge: .bottom) { backToList }
        case .needsLogin, .signInUnreadable:
            AuthFlowCoordinator(
                openRegistration: auth.openRegistration,
                joining: JoiningDevice(
                    title: String(localized: "profiles.add_sign_in_title").titleStyled,
                    subtitle: staying.isEmpty
                        ? String(localized: "profiles.add_sign_in_text_unnamed")
                        : String(localized: .profilesAddSignInText(staying, DeviceNoun.current)),
                    startsWithNewAccount: startsWithNewAccount,
                    onCancel: onBack
                )
            )
        // They can't stay without an account that works, and nobody should wait here in front of others' libraries.
        case .pendingApproval:
            NavigationStack {
                ProfileMessage(
                    title: String(localized: "profiles.add_waiting_title"),
                    texts: [String(localized: "profiles.add_waiting_text")]
                ) {
                    EmptyView()
                } actions: {
                    Button(action: onBack) {
                        ActionLabel(title: String(localized: "profiles.back_to_list").titleStyled)
                    }
                    .prominentAction()
                }
                .profileBack(action: onBack)
            }
        }
    }

    private var backToList: some View {
        ProfileQuietButton(title: String(localized: "profiles.back_to_list"), action: onBack)
    }
}

/// What the sign-in says to someone joining a device others already use.
struct JoiningDevice {
    let title: String
    let subtitle: String
    var startsWithNewAccount = false
    /// Back to the others.
    let onCancel: () -> Void
}
