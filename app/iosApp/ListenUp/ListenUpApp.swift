import AppIntents
import ListenUpActivityKit
import SwiftUI
import UIKit
@preconcurrency import Shared

@main
struct ListenUpApp: App {
    /// Present solely to answer `configurationForConnecting` for the CarPlay scene role;
    /// see `AppDelegate`. SwiftUI still owns the window scene.
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    init() {
        // Koin must be initialised before any UI (or observer) accesses it.
        ExportedKotlinPackages.com.calypsan.listenup.client.di.startDependencyInjection()
        // Before any image view: covers build their requests synchronously from the mirrored server
        // URL, and the pipeline's loader authenticates them (see `ListenUpImagePipeline`).
        ListenUpImagePipeline.install()
        // With several people on the device nobody's library opens until one of them chooses.
        if !ProfileHost.shared.isOutsideLibraries { ProfileHost.startProfile() }
        ProfileHost.shared.attach()
        Log.info("ListenUp iOS app initialized")
        // Make the app's player available to the playback App Intents (Siri, Shortcuts, Control Center).
        AppDependencyManager.shared.add(dependency: PlaybackController() as any PlaybackControlling)
        // Make the assistant's requests (search, Continue Listening, stats, shelves, speed, chapter) available
        // to their App Intents, over the shared rules Android's assistant functions use.
        AppDependencyManager.shared.add(dependency: KotlinListeningAssistant() as any ListeningAssistant)
    }

    var body: some Scene {
        WindowGroup {
            // The catalog's `AccentColor` is the adaptive brand coral (NSAccentColorName), which
            // colours prominent buttons, progress and alerts in every window. The `.tint` is still
            // needed: a SwiftUI `Toggle` fills with system green unless tinted, and the accent alone
            // does not reach it (verified in a real window on iOS 26).
            ProfileWindow()
                .tint(Color.listenUpOrange)
        }
        // The iPad menu bar: Playback, and the tabs in View. Each command acts on the focused
        // window's shell (see `ListenUpCommands`).
        .commands { ListenUpCommands() }
        // Native background app-refresh. SwiftUI registers the handler for us (the Kotlin
        // BackgroundSyncScheduler is Android-only; iOS wires this natively — see BackgroundSync).
        // The closure runs detached from the view hierarchy, so it resolves Dependencies.shared
        // directly rather than reading @Environment. connectRealtime() is a no-op when signed out
        // (the shared engine auth gate owns that), so no auth check is needed here.
        .backgroundTask(.appRefresh(BackgroundSync.taskIdentifier)) {
            await BackgroundSync.run {
                // Nobody's library is open, so there is nothing to bring up to date.
                guard await !ProfileHost.shared.isOutsideLibraries else { return }
                do {
                    try await Dependencies.shared.syncRepository.connectRealtime()
                } catch is CancellationError {
                } catch {
                    Log.error("Background sync failed", error: error)
                }
                // A download whose URL expired while it waited gets a fresh one here, without waiting for the
                // app to be opened.
                do {
                    try await Dependencies.shared.downloadService.resumeIncompleteDownloads()
                } catch is CancellationError {
                } catch {
                    Log.error("Background download reconcile failed", error: error)
                }
            }
        }
    }
}

/// One window: the open library, or while nobody's is open the people on this device.
private struct ProfileWindow: View {
    private var host: ProfileHost { .shared }

    var body: some View {
        if host.isOutsideLibraries {
            DeviceScreensView()
                // Held for whoever's library opens next.
                .onOpenURL { DeepLinkRouter.shared.receive(url: $0) }
                .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                    if let url = activity.webpageURL { DeepLinkRouter.shared.receive(url: url) }
                }
        } else {
            // Its observers read the open profile, so each profile gets new ones.
            RootView().id(host.generation)
        }
    }
}

/// Root view — created after `App.init()` so observers resolve Koin safely.
private struct RootView: View {
    @State private var auth = AuthStateObserver()
    /// Tells `ProfileHost` when this window's screens are gone.
    @State private var screens = ProfileHost.shared.openScreens()
    /// Resolved lazily on first authentication (see `.authenticated`) — never at launch, so the
    /// shared ConnectionHealthViewModel graph doesn't touch the keychain before the session exists.
    @State private var connectionHealth: ConnectionHealthObserver?
    @State private var currentUser = CurrentUserObserver()
    @State private var readiness = LibraryReadinessObserver()
    @State private var hapticsSettings = HapticsSettings()
    /// The app icon's long-press list of recent books (see `RecentBookShortcutsObserver`).
    @State private var recentShortcuts = RecentBookShortcutsObserver()
    /// This window's identity for "which window presents it" decisions (see `FrontRootWindow`).
    @State private var windowID = UUID()
    @State private var showReauthSheet = false
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dependencies) private var dependencies

    private var deepLinkRouter: DeepLinkRouter { .shared }
    private var frontRoot: FrontRootWindow { .shared }
    private var quickActions: QuickActionRouter { .shared }
    var body: some View {
        content
            .environment(currentUser)
            .environment(hapticsSettings)
            .environment(deepLinkRouter)
            // One router of each kind per process (links here, notification taps on the one push
            // coordinator): every window's shell observes them and claims from them, so a link or
            // a tap lands in exactly one window.
            .environment(PushCoordinator.shared.tapRouter)
            // Universal links: `.onOpenURL` is the reliable SwiftUI App-lifecycle delivery path
            // (cold launch *and* while running). `.onContinueUserActivity(NSUserActivityTypeBrowsingWeb)`
            // does not fire for universal links under the SwiftUI lifecycle — kept only as a
            // belt-and-suspenders and to confirm delivery in logs.
            .onOpenURL { url in
                Log.info("onOpenURL fired: \(url.host ?? "?")\(url.path)")
                deepLinkRouter.receive(url: url)
            }
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                Log.info("onContinueUserActivity fired: \(activity.webpageURL?.host ?? "nil")")
                if let url = activity.webpageURL { deepLinkRouter.receive(url: url) }
            }
            .sheet(isPresented: invitePresented) {
                if case .claimInvite(let serverURL, let code, let remoteURL) = deepLinkRouter.outcome {
                    ClaimInviteView(deepLinkServerURL: serverURL, deepLinkCode: code, deepLinkRemoteURL: remoteURL) {
                        deepLinkRouter.consume()
                    }
                }
            }
            .animation(.smooth(duration: 0.3), value: auth.state)
            // A window already active when it appears gets no scene-phase change, so it reports here.
            .onAppear { if scenePhase == .active { frontRoot.became(windowID) } }
            .onDisappear {
                frontRoot.wentAway(windowID)
                screens.wentAway()
            }
            // Start realtime sync once authenticated (initial pull + SSE firehose), mirroring the
            // Compose `MainActivity`/`AppShell`. Without this the library never populates on iOS.
            .onChange(of: auth.state, initial: true) { _, newState in
                // Dismiss the re-auth sheet the moment the user is authenticated again; the engine
                // auth gate (shared) owns resuming the firehose + forced reconcile.
                if newState == .authenticated { showReauthSheet = false }
                // Post-auth is the one moment a notification prompt makes sense (Android parity:
                // AppShell's once-per-session request). Later sign-ins re-sync the server only.
                if newState == .authenticated {
                    // Created on first authentication, not at launch, so the shared
                    // ConnectionHealthViewModel graph is only resolved once a session exists.
                    if connectionHealth == nil { connectionHealth = ConnectionHealthObserver() }
                    PushCoordinator.shared.activate()
                    // The error surface belongs to the authenticated shell, so it is built here
                    // rather than at launch — resolving the bus pre-auth would touch the shared
                    // graph before a session exists.
                    GlobalErrorObserver.activate()
                }
                activateSync()
                updateQuickActions(for: newState)
            }
            // A quick action tapped while the app is running arrives with the auth state unchanged.
            .onChange(of: quickActions.pendingBookId) { _, _ in
                quickActions.resolve(authState: auth.state, playback: PlaybackController())
            }
            // With the app on screen, a sign-in no one could read in the background (a launch before the phone's
            // first unlock) is settled rather than left blank, and goes on being tried until this task ends.
            .task(id: scenePhase) {
                if scenePhase == .active { try? await KoinHelper.shared.getSignInDecision().decideOnScreen() }
            }
            .onChange(of: scenePhase) { _, newPhase in
                if newPhase == .active {
                    frontRoot.became(windowID)
                    // Reconnect realtime sync on every foreground (single-flight, so safe), and
                    // re-run the library-setup check if we were backgrounded long enough that the
                    // cached readiness could be stale (mirrors Android's MainActivity.onResume).
                    activateSync()
                    readiness.onAppForegrounded()
                    return
                }
                // Leaving foreground: queue the first background refresh. Subsequent ones chain
                // from the .backgroundTask handler (BackgroundSync.run reschedules before working).
                if newPhase == .background {
                    BackgroundSync.schedule()
                    // The list the icon shows next is the one as of now (the book just played has its
                    // position saved by this point).
                    if auth.state == .authenticated { Task { await recentShortcuts.refresh() } }
                    // Record the background timestamp so onAppForegrounded can measure the gap.
                    readiness.onAppBackgrounded()
                }
                guard ScenePhasePolicy.shouldSavePosition(on: newPhase) else { return }

                if auth.state == .authenticated { dependencies.playerObserver.parts.keepMark() }
                let coordinator = dependencies.playerCoordinator
                var taskId: UIBackgroundTaskIdentifier = .invalid
                taskId = UIApplication.shared.beginBackgroundTask(withName: "save-position") {
                    // Expiration handler: the system reclaimed our time — end the assertion to
                    // avoid an unbalanced-background-task termination.
                    UIApplication.shared.endBackgroundTask(taskId)
                    taskId = .invalid
                }
                guard taskId != .invalid else { return }   // background time denied; nothing to do

                Task {
                    defer {
                        if taskId != .invalid {
                            UIApplication.shared.endBackgroundTask(taskId)
                            taskId = .invalid
                        }
                    }
                    await coordinator.saveCurrentPosition()
                }
            }
    }

    private var invitePresented: Binding<Bool> {
        Binding(
            get: {
                if case .claimInvite = deepLinkRouter.outcome { frontRoot.isFront(windowID) } else { false }
            },
            set: { presented in if !presented { deepLinkRouter.consume() } }
        )
    }

    /// Resolves a quick action tapped during launch, then keeps the icon's recent-book list in step
    /// with sign-in: filled and following Continue Listening while signed in, emptied on sign-out.
    /// A lapsed session keeps its list (the library is intact); a state still settling touches nothing.
    private func updateQuickActions(for state: AuthStateKind) {
        quickActions.resolve(authState: state, playback: PlaybackController())
        if state == .authenticated {
            recentShortcuts.follow(dependencies.recentBooks)
        } else if state.isSignedOut {
            recentShortcuts.clear()
        }
    }

    /// Connect realtime sync + resume downloads when authenticated, and with a lapsed session wait
    /// for its own server to come back, through the process's one
    /// sync session — every window asks the same controller, so a second iPad window adds no
    /// second session.
    private func activateSync() {
        switch auth.state {
        case .authenticated: SyncSessionController.shared.activate()
        case .sessionLapsed: SyncSessionController.shared.activate(isSignedOut: true)
        default: break
        }
    }

    @ViewBuilder
    private var content: some View {
        switch auth.state {
        case .initializing, .checkingServer:
            LaunchScreen()
        case .needsServerUrl:
            ServerFlowCoordinator()
        // Auth screens sit in a navigation stack so their titles are the system's large titles.
        case .needsSetup:
            NavigationStack { SetupView() }
        case .needsLogin, .signInUnreadable:
            AuthFlowCoordinator(openRegistration: auth.openRegistration)
        case .pendingApproval:
            NavigationStack {
                PendingApprovalView(userId: auth.pendingApprovalUserId, email: auth.pendingApprovalEmail)
            }
        case .authenticated, .sessionLapsed:
            signedInContent
        }
    }

    /// One tree for `.authenticated` and `.sessionLapsed`: a lapsed session keeps the shell mounted
    /// (library, downloads and playback all work), so moving between the two changes only the
    /// banner and the re-auth sheet, never the shell's identity. The banner’s Sign-in presents the
    /// login flow as a dismissable sheet — never a forced wall. The connection-health banner is
    /// meaningful only for a live session; its observer is created lazily on the first
    /// authentication (see `.onChange(of: auth.state)`).
    private var signedInContent: some View {
        authenticatedContent
            .safeAreaInset(edge: .top) {
                if auth.state == .sessionLapsed {
                    SessionLapsedBanner(onSignIn: { showReauthSheet = true })
                } else if isMainAppMounted, let connectionHealth {
                    ConnectionHealthBanner(
                        kind: connectionHealth.kind,
                        onDismiss: { connectionHealth.dismiss() }
                    )
                }
            }
            .sheet(isPresented: $showReauthSheet) {
                AuthFlowCoordinator(openRegistration: false)
            }
            // The player's Sign in (a session-expired book with nothing downloaded) opens the same sheet; the
            // front window's shell claims the request and calls this.
            // It captures no view: UIKit can keep an environment long after its screens (a refresh control does), and
            // this one would keep every observer here with it, one set for each change of profile.
            .environment(\.presentSignIn) { [weak auth, sheet = $showReauthSheet] in
                if auth?.state == .sessionLapsed { sheet.wrappedValue = true }
            }
    }

    /// Gate the authenticated window on library readiness. A first-run admin with no library
    /// (`needsSetup`) is routed into the setup wizard; on completion the readiness latch flips
    /// to `populating` while the initial scan runs, then `ready` and the main app mounts. The
    /// `populating` gate shows the "Building your library" screen instead of an empty shell —
    /// it fires only for the **initial** population (a returning user with books in Room is
    /// `ready` immediately; later background scans never re-arm it). A returning user goes
    /// straight to the app — setup is skipped.
    /// True once the main app (`MainTabView`) is mounted — the only phase where the
    /// connection-health banner is meaningful. The `.checking`/`.needsSetup`/`.populating`
    /// onboarding phases have no running sync session yet.
    private var isMainAppMounted: Bool {
        switch readiness.phase {
        case .ready, .checkFailed: return true
        default: return false
        }
    }

    /// Both the `.authenticated` and `.sessionLapsed` branches render this, so the error alert and the sign-out's
    /// question are attached here rather than at either call site — neither can be the one that forgets.
    private var authenticatedContent: some View {
        authenticatedPhase
            .errorAlertHost(.shared, isFrontWindow: frontRoot.isFront(windowID))
            .signOutHost(.shared, isFrontWindow: frontRoot.isFront(windowID), coversPage: true)
    }

    private var authenticatedPhase: some View {
        ShellCoveringHost(phase: readiness.phase) {
            MainTabView(owner: auth.signedInUserId)
        } cover: { covering in
            switch covering {
            case .none, .launch:
                LaunchScreen()
            case .setup:
                LibrarySetupFlowCoordinator(onComplete: { readiness.onLibrarySetupComplete() })
            case .populating:
                LibraryScanView(
                    progress: readiness.scanProgress,
                    stalled: readiness.isPopulatingStalled,
                    onContinue: { readiness.onContinueToPartialLibrary() }
                )
            }
        }
    }
}

/// Shown while the app initialises: the launch screen's plain system background, continued, with a
/// spinner once the wait is long enough to notice.
///
/// HIG, Launching: "Downplay the launch experience … A launch screen isn't part of an onboarding
/// experience or a splash screen"; "if your app displays a solid color before transitioning to the
/// first screen, create a launch screen that displays only that solid color". The branded gradient
/// and logo it replaces flashed between the system's blank launch screen and the first real screen.
private struct LaunchScreen: View {
    @State private var showsProgress = false

    var body: some View {
        ZStack {
            Color(.systemBackground).ignoresSafeArea()
            if showsProgress {
                ProgressView()
            }
        }
        // A spinner that appears and vanishes within a blink reads as a flicker; show it only once
        // the start-up is slow enough for someone to wonder.
        .task {
            try? await Task.sleep(for: .milliseconds(400))
            showsProgress = true
        }
    }
}
