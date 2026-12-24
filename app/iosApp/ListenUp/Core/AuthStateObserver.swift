import SwiftUI
@preconcurrency import Shared

/// Observes the KMP auth-state flow and exposes it as SwiftUI-native state.
/// The single source of truth for authentication state in the iOS app — placed at
/// the app root, it drives top-level navigation.
@Observable
final class AuthStateObserver {

    // MARK: - State

    private(set) var state: AuthStateKind = .initializing
    private(set) var openRegistration: Bool = false
    /// Who is signed in, a lapsed session included; what they leave behind in a window is kept under this.
    private(set) var signedInUserId: String = ""
    private(set) var pendingApprovalUserId: String = ""
    private(set) var pendingApprovalEmail: String = ""

    // MARK: - Dependencies

    private let authSession: any AuthSession
    private let bridge = FlowBridge()

    // MARK: - Init

    /// Observes only: the sign-in is decided once per process, by the decision `ListenUpApp.init` starts.
    init(authSession: any AuthSession = KoinHelper.shared.getAuthSession()) {
        self.authSession = authSession
        bridge.bind(authSession.authState) { [weak self] authState in
            self?.apply(authState)
        }
    }

    // MARK: - Mapping

    private func apply(_ authState: AuthState) {
        switch authState.sealedType() {
        case .needsLogin(let loginType):
            openRegistration = loginType.value.openRegistration
        case .pendingApproval(let pendingType):
            pendingApprovalUserId = pendingType.value.userIdString
            pendingApprovalEmail = pendingType.value.email
        case .authenticated(let signedIn):
            signedInUserId = signedIn.value.userIdString
        case .sessionLapsed(let lapsed):
            signedInUserId = lapsed.value.userIdString
        case .initializing, .needsServerUrl, .checkingServer, .needsSetup:
            break
        }
        state = AuthStateKind(authState)
    }
}

/// Flattened auth state for SwiftUI `switch` — associated data lives on the observer.
enum AuthStateKind: Equatable {
    case initializing
    case needsServerUrl
    case checkingServer
    case needsSetup
    case needsLogin
    /// The sign-in screen, shown only because the stored sign-in can't be read: nobody signed out, so nothing a
    /// sign-out undoes is undone, and the stored sign-in takes its place once it can be read.
    case signInUnreadable
    case pendingApproval
    case authenticated
    /// Credentials dead, local data intact — shell stays mounted with a sign-in banner (never a wall).
    case sessionLapsed
}

extension AuthStateKind {
    /// Whether it is settled that no one is signed in: what walls the car and empties the icon's recent-book list.
    var isSignedOut: Bool {
        switch self {
        case .needsServerUrl, .needsSetup, .needsLogin, .pendingApproval:
            true
        case .initializing, .checkingServer, .signInUnreadable, .authenticated, .sessionLapsed:
            false
        }
    }

    init(_ state: AuthState) {
        self = switch state.sealedType() {
        case .initializing: .initializing
        case .needsServerUrl: .needsServerUrl
        case .checkingServer: .checkingServer
        case .needsSetup: .needsSetup
        case .needsLogin(let login): login.value.storedSignInUnreadable ? .signInUnreadable : .needsLogin
        case .pendingApproval: .pendingApproval
        case .authenticated: .authenticated
        case .sessionLapsed: .sessionLapsed
        }
    }
}
