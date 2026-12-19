import Foundation
@preconcurrency import Shared

/// Whether the car shows the sign-in wall instead of the library, for the car session.
///
/// The same wall Android Auto puts up (`browseNeedsSignIn`): only once the sign-in is decided and no one is signed in.
/// The startup states never wall, so a car that connects while a stored session is still being read shows the library
/// this device holds rather than flashing a prompt; a lapsed session keeps its library too (never stranded). The flag
/// follows the shared auth state both ways, so signing in or out on the phone changes the car in place.
@Observable
final class CarPlaySignInWrapper {
    private(set) var isWallUp = false

    private let bridge = FlowBridge()

    init(authSession: any AuthSession = KoinHelper.shared.getAuthSession()) {
        bridge.bind(authSession.authState) { [weak self] state in
            self?.isWallUp = Self.wallIsUp(for: Self.kind(of: state))
        }
    }

    /// Follows `kinds` as they arrive: the seam a test signs a listener in and out through.
    init<S: AsyncSequence>(kinds: S) where S.Element == AuthStateKind {
        bridge.bind(kinds) { [weak self] kind in
            self?.isWallUp = Self.wallIsUp(for: kind)
        }
    }

    /// Whether `kind` walls the car: a decided sign-in outside the shell.
    static func wallIsUp(for kind: AuthStateKind) -> Bool {
        switch kind {
        case .needsServerUrl, .needsSetup, .needsLogin, .pendingApproval:
            true
        case .initializing, .checkingServer, .authenticated, .sessionLapsed:
            false
        }
    }

    private static func kind(of state: AuthState) -> AuthStateKind {
        switch state.sealedType() {
        case .initializing: .initializing
        case .needsServerUrl: .needsServerUrl
        case .checkingServer: .checkingServer
        case .needsSetup: .needsSetup
        case .needsLogin: .needsLogin
        case .pendingApproval: .pendingApproval
        case .authenticated: .authenticated
        case .sessionLapsed: .sessionLapsed
        }
    }
}
