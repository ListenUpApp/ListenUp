import Foundation
import ListenUpActivityKit
import ListenupContract
import Testing
@preconcurrency import Shared
@testable import ListenUp

/// Pins how a share link reaches the app: an invite is claimed without asking about the connected
/// server, and a book opens only on the server its link came from.
///
/// **Wait causally, never on a clock.** `FlowBridge` delivers the `pendingTarget` emission through
/// a main-*queue* hop out of the Kotlin collector, so the resolve lands only when the main thread
/// has a free moment. Under the full parallel suite it may not have one for tens of seconds: every
/// other `@MainActor` test is queued on the same thread, and CI caught the app process in exactly
/// that state — the media/Now-Playing and cover suites held the main thread solid for ~30 s, with
/// the runtime even reporting a `Hang Risk` priority inversion (a user-interactive thread parked in
/// `dispatch_semaphore_wait` behind Default-QoS work). A wall-clock poll cannot survive that: its
/// deadline expires while the delivery it is waiting for is still queued behind the other suites,
/// and the poll's own 50 Hz wake-ups are themselves main-actor work that crowds the queue further.
/// `awaitObservation` suspends on the `@Observable` mutation instead — it enqueues nothing while it
/// waits, so the delivery gets its slot, and the per-test execution-time allowance (120 s in CI)
/// remains the bound if the resolve genuinely never happens.
@Suite("DeepLinkRouter")
struct DeepLinkRouterTests {

    @Test func inviteTargetMapsToClaimInvite() async throws {
        let manager = DeepLinkManager()
        let router = DeepLinkRouter(deepLinkManager: manager)

        let expected = DeepLinkRouter.Outcome.claimInvite(
            serverURL: "https://lib.example.com",
            code: "JOIN9",
            remoteURL: nil
        )
        manager.setPendingTarget(target: ShareTargetInvite(serverUrl: "https://lib.example.com", code: "JOIN9", remoteUrl: nil))
        await awaitObservation { router.outcome == expected }

        #expect(router.outcome == expected)
    }

    /// Covers the full `receive(url:)` → `ShareLinkCodec.decode` → `pendingTarget` → resolve seam
    /// that a delivery modifier (`.onOpenURL`) feeds — the end-to-end path the prior invite fixes
    /// never exercised. URL is the real universal-link shape (query payload per #971) with a
    /// synthetic code, incl. a percent-encoded cleartext-LAN `server` and a non-standard port.
    @Test func receiveDecodesUniversalLinkIntoClaimInvite() async throws {
        let manager = DeepLinkManager()
        let router = DeepLinkRouter(deepLinkManager: manager)

        let url = URL(
            string: "https://link.listenup.audio/o?t=invite&server=http%3A%2F%2F192.168.86.250%3A8080&code=TESTINVITECODE"
        )!
        router.receive(url: url)

        let expected = DeepLinkRouter.Outcome.claimInvite(
            serverURL: "http://192.168.86.250:8080",
            code: "TESTINVITECODE",
            remoteURL: nil
        )
        await awaitObservation { router.outcome == expected }

        #expect(router.outcome == expected)
    }

    /// A link that carries an optional `remote=` (WAN) URL surfaces it on the outcome, so the claim
    /// flow can fall back to it when the invitee is off the local network.
    @Test func receiveCarriesTheRemoteURLFromTheLink() async throws {
        let manager = DeepLinkManager()
        let router = DeepLinkRouter(deepLinkManager: manager)

        let url = URL(
            string: "https://link.listenup.audio/o?t=invite&server=http%3A%2F%2F192.168.1.5%3A8080&code=JOIN9&remote=https%3A%2F%2Flib.example.com"
        )!
        router.receive(url: url)

        let expected = DeepLinkRouter.Outcome.claimInvite(
            serverURL: "http://192.168.1.5:8080",
            code: "JOIN9",
            remoteURL: "https://lib.example.com"
        )
        await awaitObservation { router.outcome == expected }
        #expect(router.outcome == expected)
    }

    // MARK: - Another device's code

    @Test func aScannedCodeOpensTheQuestionInOneWindow() async {
        let manager = DeepLinkManager()
        let router = DeepLinkRouter(deepLinkManager: manager)
        router.receive(url: URL(string: "https://link.listenup.audio/o?t=device&code=K7QF2M9X&i=inst-1&n=Home")!)
        await awaitObservation { router.outcome != .none }

        let front = UUID()
        router.sceneBecameActive(front)
        #expect(router.claimShellOutcome(for: UUID()) == nil)
        #expect(
            router.claimShellOutcome(for: front)
                == .signInDevice(DeviceCodeLink(code: "K7QF2M9X", serverID: "inst-1", serverName: "Home"))
        )
        #expect(router.claimShellOutcome(for: front) == nil)
    }

    // MARK: - Book links

    @Test func aBookFromTheConnectedServerOpens() async {
        #expect(await outcome(forBookFrom: "inst-1", connectedTo: "inst-1") == .openBook(id: "b1"))
    }

    @Test func aBookFromAnotherServerIsRefused() async {
        #expect(await outcome(forBookFrom: "inst-1", connectedTo: "inst-2") == .wrongServer)
    }

    @Test func aBookLinkWithNoServerConnectedSaysSo() async {
        #expect(await outcome(forBookFrom: "inst-1", connectedTo: nil) == .notConnected)
    }

    /// A link from before links named their server opens on whichever server is connected.
    @Test func aBookLinkThatNamesNoServerOpensOnTheConnectedOne() async {
        #expect(await outcome(forBookFrom: nil, connectedTo: "inst-1") == .openBook(id: "b1"))
    }

    private func outcome(forBookFrom source: String?, connectedTo connected: String?) async -> DeepLinkRouter.Outcome {
        let manager = DeepLinkManager()
        let router = DeepLinkRouter(deepLinkManager: manager, connectedServerID: { connected })
        manager.setPendingTarget(
            target: ShareTargetBook(bookId: BookId(value: "b1"), serverInstanceId: source, serverUrl: nil)
        )
        await awaitObservation { router.outcome != .none }
        return router.outcome
    }

    // MARK: - One window

    /// Why the router is one per process: every router over the same manager resolves the same
    /// link, so two of them present it twice. `RootView` used to build one per window.
    @Test func twoRoutersOverOneManagerBothResolveTheSameLink() async throws {
        let manager = DeepLinkManager()
        let first = DeepLinkRouter(deepLinkManager: manager)
        let second = DeepLinkRouter(deepLinkManager: manager)
        let url = URL(
            string: "https://link.listenup.audio/o?t=invite&server=http%3A%2F%2F192.168.1.5%3A8080&code=JOIN9"
        )!
        first.receive(url: url)

        let expected = DeepLinkRouter.Outcome.claimInvite(
            serverURL: "http://192.168.1.5:8080", code: "JOIN9", remoteURL: nil
        )
        await awaitObservation { first.outcome == expected && second.outcome == expected }
        #expect(first.outcome == expected)
        #expect(second.outcome == expected)
    }

    /// With several iPad windows open, a book link opens in the front window only — every shell
    /// observes the router, and before the claim each of them pushed the book.
    @Test func aBookLinkOpensInExactlyOneWindow() {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        let front = UUID()
        let back = UUID()
        router.sceneBecameActive(back)
        router.sceneBecameActive(front)
        router.deliver(.openBook(id: "b1"))

        #expect(router.claimShellOutcome(for: back) == nil)
        #expect(router.claimShellOutcome(for: front) == .openBook(id: "b1"))
        #expect(router.claimShellOutcome(for: front) == nil)
        #expect(router.claimShellOutcome(for: back) == nil)
        #expect(router.outcome == .none)
    }

    /// A link that cannot open (another server, or none) is explained once, in one window.
    @Test func anUnopenableBookLinkIsExplainedInOneWindow() {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        let front = UUID()
        router.sceneBecameActive(front)
        router.deliver(.wrongServer)

        #expect(router.claimShellOutcome(for: UUID()) == nil)
        #expect(router.claimShellOutcome(for: front) == .wrongServer)
        #expect(router.claimShellOutcome(for: front) == nil)
    }

    /// Before any window has reported (a cold launch from the link), the first shell takes it.
    @Test func aColdLaunchLinkGoesToTheFirstShell() {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        router.deliver(.openBook(id: "b1"))
        #expect(router.claimShellOutcome(for: UUID()) == .openBook(id: "b1"))
    }

    /// A closed front window stops holding links hostage.
    @Test func aClosedFrontWindowReleasesTheLink() {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        let closed = UUID()
        router.sceneBecameActive(closed)
        router.sceneWentAway(closed)
        router.deliver(.notConnected)
        #expect(router.claimShellOutcome(for: UUID()) == .notConnected)
    }

    /// An invite is the root's to present (it is shown before sign-in); no tab shell claims it.
    @Test func noShellClaimsAnInvite() {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        let invite = DeepLinkRouter.Outcome.claimInvite(serverURL: "https://a.example", code: "C", remoteURL: nil)
        router.deliver(invite)
        #expect(router.claimShellOutcome(for: UUID()) == nil)
        #expect(router.outcome == invite)
    }

    /// "Search ListenUp" (the Search App Shortcut) asks the shell to open Search: the front window
    /// takes the request once, like a book link.
    @Test func aSearchRequestIsClaimedOnceByTheFrontWindow() {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        let front = UUID()
        let back = UUID()
        router.sceneBecameActive(back)
        router.sceneBecameActive(front)

        router.requestSearch()

        #expect(router.claimShellOutcome(for: back) == nil)
        #expect(router.claimShellOutcome(for: front) == .openSearch)
        #expect(router.claimShellOutcome(for: front) == nil)
    }

    /// The intent can fire before any shell exists (cold launch): the request waits for the first one.
    @Test func aSearchRequestFromAColdLaunchGoesToTheFirstShell() {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        router.requestSearch()
        #expect(router.claimShellOutcome(for: UUID()) == .openSearch)
    }

    // MARK: - Widget taps

    /// A widget's tap is claimed once, by the front window, like any other link.
    @Test(arguments: [
        (WidgetTap.book(id: "b1"), DeepLinkRouter.Outcome.openListening(bookId: "b1")),
        (WidgetTap.play(bookId: "b2"), DeepLinkRouter.Outcome.playBook(id: "b2")),
        (WidgetTap.library, DeepLinkRouter.Outcome.openLibrary),
    ])
    func aWidgetTapReachesTheFrontWindowOnce(tap: WidgetTap, expected: DeepLinkRouter.Outcome) {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        let front = UUID()
        router.sceneBecameActive(front)

        router.receive(url: tap.url)

        #expect(router.claimShellOutcome(for: UUID()) == nil)
        #expect(router.claimShellOutcome(for: front) == expected)
        #expect(router.claimShellOutcome(for: front) == nil)
    }

    // MARK: - Nobody's library open

    /// Someone who follows a link and must first say who they are still gets where the link leads.
    @Test func aLinkWaitsForTheNextLibraryToOpen() async throws {
        let router = DeepLinkRouter(isOutsideLibraries: true, deepLinkManager: DeepLinkManager())
        let url = try #require(URL(
            string: "https://link.listenup.audio/o?t=invite&server=http%3A%2F%2F192.168.1.5%3A8080&code=JOIN9"
        ))
        router.receive(url: url)
        #expect(router.outcome == .none)

        router.enterProfile()

        let expected = DeepLinkRouter.Outcome.claimInvite(
            serverURL: "http://192.168.1.5:8080", code: "JOIN9", remoteURL: nil
        )
        await awaitObservation { router.outcome == expected }
        #expect(router.outcome == expected)
    }

    /// A widget still on screen shows the last listener's book, which is not the next one's to open.
    @Test func aWidgetTapDoesNotWaitForTheNextLibrary() {
        let router = DeepLinkRouter(isOutsideLibraries: true, deepLinkManager: DeepLinkManager())
        router.receive(url: WidgetTap.play(bookId: "b1").url)
        router.requestSearch()
        router.enterProfile()
        #expect(router.outcome == .none)
    }

    /// "Sign in" only opens the app, which is already on sign-in: nothing may wait there to happen after it.
    @Test func aSignInTapLeavesNothingWaiting() {
        let router = DeepLinkRouter(deepLinkManager: DeepLinkManager())
        router.receive(url: WidgetTap.signIn.url)
        #expect(router.outcome == .none)
    }
}
