import SwiftUI
@preconcurrency import Shared

/// Somebody's library, or "Who's Listening?" while none is open.
struct RootView: View {
    @State private var host = ProfileHost.shared

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if host.isOutsideLibraries {
                DeviceScreensView()
            } else {
                ProfileView().id(host.generation)
            }
        }
        .modifier(RestsWhenLeftAlone(isListening: !host.isOutsideLibraries && TelevisionPlayer.isListening))
    }
}

/// Shows the one page that fits whoever is signed in, or nobody.
private struct ProfileView: View {
    /// Tells `ProfileHost` when these screens are gone: what they read closes then.
    @State private var screens = ProfileHost.shared.openScreens()
    @State private var auth = AuthStateObserver()
    @State private var welcome = WelcomeHold()
    /// Whether they left the app with a book playing.
    @State private var hasLeft = false
    /// Whether others have a profile here too. That can't change while this one is open.
    @State private var isShared = IosProfiles.shared.screens.isShared
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ZStack { page }
            .animation(.smooth(duration: 0.3), value: place)
            // A sign-in that couldn't be read at launch goes on being tried for as long as the app is on screen.
            .task(id: scenePhase) {
                if scenePhase == .active { try? await KoinHelper.shared.getSignInDecision().decideOnScreen() }
            }
            .onChange(of: auth.state, initial: true) { connect() }
            .onChange(of: scenePhase) {
                connect()
                guard place.closesOnLeaving(isShared: isShared) else { return }
                switch scenePhase {
                case .background where TelevisionPlayer.isListening:
                    hasLeft = true
                    LeavingTheApp.savePlace()
                case .background: LeavingTheApp.closeLibrary()
                case .active:
                    // What they left playing has ended, and somebody else may have the remote now.
                    if hasLeft, !TelevisionPlayer.isListening { showPeople() }
                    hasLeft = false
                default: break
                }
            }
            .onDisappear { screens.wentAway() }
    }

    private var place: Place { Place(auth.state, isWelcoming: welcome.isCodeOnScreen) }

    private func showPeople() { IosProfiles.shared.screens.switchProfile() }

    /// Back from a page that keeps this person out of their library leads to the others, where there are any.
    private var onBack: (() -> Void)? {
        guard isShared else { return nil }
        return { showPeople() }
    }

    @ViewBuilder
    private var page: some View {
        switch place {
        case .opening: OpeningView(isLookingForServer: auth.state == .checkingServer)
        case .server: SelectServerView(onBack: onBack)
        case .serverNotSetUp: ServerNotSetUpView(onBack: onBack)
        case .signIn: SignInView(welcome: welcome, isInLibrary: auth.state.isInLibrary, onBack: onBack)
        case .waitingForApproval:
            WaitingForApprovalView(userId: auth.pendingApprovalUserId, email: auth.pendingApprovalEmail)
                .leadsBack(onBack)
        case .library: LibraryTabs(isSignedOut: auth.state == .sessionLapsed)
        }
    }

    /// Asking again while a connection is open does nothing. With a lapsed session nothing is sent, but it goes on
    /// when its own server is back at this address.
    private func connect() {
        guard auth.state.isInLibrary, scenePhase != .background else { return }
        SyncSessionController.television.activate(isSignedOut: auth.state == .sessionLapsed)
    }
}

/// Keeps the library back until whoever signed in with a code has been greeted.
@Observable
final class WelcomeHold {
    var isCodeOnScreen = false
}

/// The page the app is on.
enum Place: Equatable {
    case opening
    case server
    case serverNotSetUp
    case signIn
    case waitingForApproval
    case library

    init(_ state: AuthStateKind, isWelcoming: Bool) {
        self = switch state {
        case .initializing, .checkingServer: .opening
        case .needsServerUrl: .server
        case .needsSetup: .serverNotSetUp
        case .needsLogin, .signInUnreadable: .signIn
        case .pendingApproval: .waitingForApproval
        case .authenticated, .sessionLapsed: isWelcoming ? .signIn : .library
        }
    }

    /// Whether the profile closes as its person leaves the app. On a television others use too it does on every page,
    /// so that nobody opens the app on somebody else's way in.
    func closesOnLeaving(isShared: Bool) -> Bool { self == .library || isShared }
}

extension AuthStateKind {
    /// Whether somebody's library can be shown, their sign-in having lapsed or not.
    var isInLibrary: Bool { self == .authenticated || self == .sessionLapsed }
}

extension SyncSessionController {
    /// Keeps the library up to date. Nothing is downloaded on a television.
    static let television = makeForTelevision()

    private static func makeForTelevision() -> SyncSessionController {
        SyncSessionController(
            connectRealtime: {
                // It runs a moment after it was asked for, and by then the library may have closed.
                guard !ProfileHost.shared.isOutsideLibraries else { return }
                do {
                    try await KoinHelper.shared.getSyncRepository().connectRealtime()
                } catch is CancellationError {
                } catch {
                    Log.error("Realtime sync connect failed", error: error)
                }
            },
            resumeDownloads: {}
        )
    }
}

/// Black, like the launch screen before it, a spinner once the wait is long enough to notice, and words once it is
/// longer than that.
private struct OpeningView: View {
    /// Whether the server is being asked, which is what may take long.
    let isLookingForServer: Bool

    @State private var showsProgress = false
    @State private var isSlow = false

    var body: some View {
        VStack(spacing: 40) {
            if showsProgress { ProgressView().accessibilityHidden(true) }
            if let words { Text(words) }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        // Keeps the focus for the button on the page that follows. Lost here, it stays lost, and Back leaves the app.
        .focusable()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(words ?? String(localized: "tv.loading_books_a11y"))
        .task {
            try? await Task.sleep(for: .milliseconds(400))
            showsProgress = true
            try? await Task.sleep(for: .seconds(2))
            if !Task.isCancelled { isSlow = true }
        }
        .onChange(of: words) { _, words in if let words { VoiceOverAnnouncement.post(words) } }
    }

    private var words: String? {
        isSlow && isLookingForServer ? String(localized: "tv.looking_for_server") : nil
    }
}
