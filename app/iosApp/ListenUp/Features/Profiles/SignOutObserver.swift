import Observation
@preconcurrency import Shared

/// How far a sign-out has come, as the screens show it.
enum SignOutPhase {
    case idle
    /// It is sending what the server doesn't have yet, or ending the session.
    case busy
    /// It asks before it loses something.
    case asking
}

/// What a sign-out is told, and what it says. The shared `SignOut` answers; a test puts its own in its place.
protocol SigningOut: AnyObject {
    func start()
    func goAhead()
    func cancel()
    func follow(on bridge: FlowBridge, show: @escaping (SignOutPhase) -> Void)
}

extension SignOut: SigningOut {
    func follow(on bridge: FlowBridge, show: @escaping (SignOutPhase) -> Void) {
        bridge.bind(step) { step in show(step.isBusy ? .busy : step.isQuestion ? .asking : .idle) }
    }
}

/// Follows the sign-out that was started last, until it is over. Only that one is followed, so a question is asked once
/// wherever in the app it began.
@Observable
final class SignOutObserver {
    private(set) var phase = SignOutPhase.idle
    /// Counts the tries: a question asked again is a new one.
    private(set) var attempt = 0

    private let find: () -> any SigningOut
    private var signOut: (any SigningOut)?
    private let bridge = FlowBridge()

    /// `find` answers what signs out whoever is listening now.
    init(_ find: @escaping () -> any SigningOut) {
        self.find = find
    }

    var isBusy: Bool { phase == .busy }

    /// Starts a sign-out. While one asks, this tries it again: a question nobody saw must not keep them here.
    func start() {
        guard !isBusy else { return }
        bridge.cancelAll()
        attempt += 1
        phase = .busy
        let signOut = find()
        self.signOut = signOut
        // Started first, so that the idle it was in isn't taken for its end.
        signOut.start()
        signOut.follow(on: bridge) { [weak self] in self?.show($0) }
    }

    /// "Sign out anyway".
    func goAhead() {
        guard phase == .asking else { return }
        phase = .busy
        signOut?.goAhead()
    }

    /// Cancel: they stay signed in. It says so itself, by going idle.
    func cancel() { signOut?.cancel() }

    private func show(_ now: SignOutPhase) {
        phase = now
        guard now == .idle else { return }
        signOut = nil
        bridge.cancelAll()
    }
}
