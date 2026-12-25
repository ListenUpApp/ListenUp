import ListenUpActivityKit
import ListenupContract
import SwiftUI
@preconcurrency import Shared

/// Observes the shared `DeepLinkManager.pendingTarget`, resolves it once, and exposes a
/// native Swift outcome the SwiftUI layer reacts to. Invite targets are presented at the
/// root (pre-auth); book targets resolve against the connected server and are pushed by the
/// authenticated tab shell. Bridged Kotlin `ShareTarget`s are mapped to native values here
/// (never handed to a view) per the iOS data-boundary rule.
@Observable
final class DeepLinkRouter {

    /// The resolved, view-facing outcome of the current pending share-link target.
    enum Outcome: Equatable {
        case none
        case claimInvite(serverURL: String, code: String, remoteURL: String?)
        case openBook(id: String)
        /// Another device's code was scanned: ask whether to sign it in.
        case signInDevice(DeviceCodeLink)
        /// The Search App Shortcut: show Search with the cursor in its field.
        case openSearch
        /// A widget's tap: show that book's player when it is loaded, else its page.
        case openListening(bookId: String)
        /// A widget's Continue Listening row: play that book and show the player.
        case playBook(id: String)
        /// "Start a book" on a widget or in Control Center.
        case openLibrary
        case wrongServer
        case notConnected
    }

    private(set) var outcome: Outcome = .none

    /// The window most recently brought to the front, which takes the next book link.
    private(set) var frontSceneID: UUID?

    private let currentManager: () -> DeepLinkManager
    /// Nil while nobody's library is open.
    private var deepLinkManager: DeepLinkManager?
    /// A link that arrived while nobody's library was open, for whoever opens one next: following it is what they are
    /// opening ListenUp for.
    private var heldLink: URL?
    private let connectedServerID: () async -> String?
    private let bridge = FlowBridge()

    /// The process's one router. Every window's root and tab shell use this instance, which is
    /// what lets `claimShellOutcome(for:)` hand a link to exactly one of them.
    static let shared = DeepLinkRouter()

    /// - Parameters:
    ///   - connectedServerID: The id of the server this app is connected to, or nil for none;
    ///     a book link opens only on the server it came from.
    ///   - isOutsideLibraries: Whether nobody's library is open now.
    init(
        isOutsideLibraries: Bool = ProfileHost.shared.isOutsideLibraries,
        deepLinkManager: @escaping @autoclosure () -> DeepLinkManager = Dependencies.shared.deepLinkManager,
        connectedServerID: @escaping () async -> String? = {
            try? await Dependencies.shared.serverConfig.getConnectedServerId()
        }
    ) {
        currentManager = deepLinkManager
        self.connectedServerID = connectedServerID
        if !isOutsideLibraries { enterProfile() }
    }

    /// Drops a link meant for the profile being closed.
    func leaveProfile() {
        bridge.cancelAll()
        deepLinkManager = nil
        outcome = .none
    }

    func enterProfile() {
        let manager = currentManager()
        deepLinkManager = manager
        bridge.bind(manager.pendingTarget) { [weak self] target in
            self?.resolve(target)
        }
        if let heldLink {
            self.heldLink = nil
            receive(url: heldLink)
        }
    }

    /// Decode an incoming universal-link URL and stash it on the shared
    /// seam; the `pendingTarget` binding above drives `resolve`.
    func receive(url: URL) {
        if let tap = WidgetTap(url: url) { return receive(tap) }
        guard let deepLinkManager else {
            heldLink = url
            return
        }
        // Redact the query when logging — it carries the invite `code` (a bearer secret)
        // and the server URL. Host + path (`link.listenup.audio/o`) is enough to trace delivery.
        let safe = "\(url.host ?? "?")\(url.path)"
        guard let target = ShareLinkCodec.shared.decode(raw: url.absoluteString) else {
            Log.error("DeepLink: decode returned nil for \(safe)")
            return
        }
        Log.info("DeepLink: decoded a share target from \(safe)")
        deepLinkManager.setPendingTarget(target: target)
    }

    /// Holds a widget's tap until the front window's shell claims it. "Sign in" and "Choose a profile" hold nothing: the
    /// app opens there. Nor does any tap while nobody's library is open: its book is the last listener's.
    func receive(_ tap: WidgetTap) {
        guard deepLinkManager != nil else { return }
        switch tap {
        case .book(let id): deliver(.openListening(bookId: id))
        case .play(let bookId): deliver(.playBook(id: bookId))
        case .library: deliver(.openLibrary)
        case .signIn, .chooseProfile: break
        }
    }

    /// Clear the outcome + the shared pending target after the UI has consumed it.
    func consume() {
        outcome = .none
        deepLinkManager?.consumeTarget()
    }

    /// "Search ListenUp" asked the shell to open Search. Held like a book link until the front
    /// window's shell claims it, so it survives a cold launch from the shortcut.
    func requestSearch() {
        if deepLinkManager != nil { deliver(.openSearch) }
    }

    /// Sets the resolved outcome. The Kotlin resolution calls it; tests use it to stand in for a
    /// resolution that needs a connected server.
    func deliver(_ outcome: Outcome) {
        self.outcome = outcome
    }

    // MARK: - One window per link

    /// A window's tab shell became active: it is now the one a link should open in.
    func sceneBecameActive(_ sceneID: UUID) { frontSceneID = sceneID }

    /// A window's tab shell went away; if it was the front one, the next claimant may take links.
    func sceneWentAway(_ sceneID: UUID) {
        if frontSceneID == sceneID { frontSceneID = nil }
    }

    /// Hands a book link's outcome to `sceneID` — and consumes it — when that window is the one to
    /// show it. Every other window gets nil, so one link never opens the book in two windows (every
    /// shell observes this router). Invites are never claimed here: the root presents them.
    func claimShellOutcome(for sceneID: UUID) -> Outcome? {
        switch outcome {
        case .openBook, .signInDevice, .openSearch, .openListening, .playBook, .openLibrary, .wrongServer,
             .notConnected: break
        case .none, .claimInvite: return nil
        }
        guard FrontWindow.receives(sceneID, frontSceneID: frontSceneID) else { return nil }
        let claimed = outcome
        consume()
        return claimed
    }

    private func resolve(_ target: ShareTarget?) {
        guard let target else { outcome = .none; return }
        switch target.sealedType() {
        case .invite(let inviteType):
            let invite = inviteType.value
            Log.info("DeepLink: resolved invite → presenting claim sheet")
            deliver(.claimInvite(serverURL: invite.serverUrl, code: invite.code, remoteURL: invite.remoteUrl))
        case .book(let bookType):
            let book = bookType.value
            Task { [weak self] in await self?.resolveBook(book) }
        case .deviceSignIn(let codeType):
            let code = codeType.value
            deliver(.signInDevice(DeviceCodeLink(
                code: code.userCode, serverID: code.serverInstanceId, serverName: code.serverName
            )))
        }
    }

    private func resolveBook(_ book: ShareTargetBook) async {
        let connectedId = await connectedServerID()
        switch ShareTargetResolver.shared.resolve(target: book, connectedInstanceId: connectedId).sealedType() {
        case .openBook(let openType):
            let open = openType.value
            deliver(.openBook(id: open.bookId.value))
        case .wrongServer:
            deliver(.wrongServer)
        case .notConnected:
            deliver(.notConnected)
        case .openInviteClaim, .openDeviceSignIn, .noAccess:
            consume()
        }
    }
}
