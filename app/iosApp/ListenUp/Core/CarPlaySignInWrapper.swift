import Foundation
@preconcurrency import Shared

/// Whether the car shows the sign-in wall instead of the library, for the car session.
///
/// The same wall Android Auto puts up (`browseNeedsSignIn`): only once the sign-in is decided and no one is signed in.
/// A sign-in still undecided never walls, so a car that connects while a stored session is still being read, or can't
/// be, shows the library this device holds rather than flashing a prompt; a lapsed session keeps its library too
/// (never stranded). The flag follows the shared auth state both ways, so signing in or out on the phone changes the
/// car in place.
@Observable
final class CarPlaySignInWrapper {
    private(set) var isWallUp = false

    private let bridge = FlowBridge()

    init(authSession: any AuthSession = KoinHelper.shared.getAuthSession()) {
        bridge.bind(authSession.authState) { [weak self] state in
            self?.isWallUp = AuthStateKind(state).isSignedOut
        }
    }

    /// Follows `kinds` as they arrive: the seam a test signs a listener in and out through.
    init<S: AsyncSequence>(kinds: S) where S.Element == AuthStateKind {
        bridge.bind(kinds) { [weak self] kind in
            self?.isWallUp = kind.isSignedOut
        }
    }
}
