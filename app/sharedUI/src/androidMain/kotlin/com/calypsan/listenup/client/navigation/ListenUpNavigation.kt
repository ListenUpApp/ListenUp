package com.calypsan.listenup.client.navigation

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.ui.NavDisplay
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.data.repository.DeepLinkManager
import com.calypsan.listenup.client.data.repository.ShortcutAction
import com.calypsan.listenup.client.data.repository.ShortcutActionManager
import com.calypsan.listenup.client.design.DeviceProfiles
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.design.components.FullScreenLoadingIndicator
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import com.calypsan.listenup.client.design.components.ProvideNowPlayingInsets
import com.calypsan.listenup.client.design.components.ProvideRestrictedBookIds
import com.calypsan.listenup.client.design.components.StandingOffer
import com.calypsan.listenup.client.design.components.StandingOfferArea
import com.calypsan.listenup.client.design.components.isMiniPlayerShown
import com.calypsan.listenup.client.design.components.latchFootprint
import com.calypsan.listenup.client.design.transitions.LocalHeroTransitionScope
import com.calypsan.listenup.client.design.util.LocalUnsavedWorkHolds
import com.calypsan.listenup.client.design.util.UnsavedWorkHolds
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.isInShell
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.ServerChoice
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.features.bulkedit.PendingSelectionExit
import com.calypsan.listenup.client.features.nowplaying.LocalPlayerPart
import com.calypsan.listenup.client.features.nowplaying.MiniBarHeight
import com.calypsan.listenup.client.features.nowplaying.NowPlayingHost
import com.calypsan.listenup.client.features.nowplaying.TvNowPlayingHost
import com.calypsan.listenup.client.features.nowplaying.morph.LocalPlayerMorph
import com.calypsan.listenup.client.features.nowplaying.morph.rememberPlayerMorph
import com.calypsan.listenup.client.features.nowplaying.rememberPlayerPart
import com.calypsan.listenup.client.features.rest.RestOverPlayingBook
import com.calypsan.listenup.client.features.setup.SetupCheckFailedScreen
import com.calypsan.listenup.client.features.shell.ShellDestination
import com.calypsan.listenup.client.features.shell.components.AppMessages
import com.calypsan.listenup.client.features.shell.components.ConnectionHealthBanner
import com.calypsan.listenup.client.features.shell.shellDestinationSaver
import com.calypsan.listenup.client.features.tv.TvEndReached
import com.calypsan.listenup.client.features.tv.TvMediaKeys
import com.calypsan.listenup.client.features.tv.UnderTvBanner
import com.calypsan.listenup.client.navigation.entries.TvSearchEntry
import com.calypsan.listenup.client.navigation.entries.adminEntries
import com.calypsan.listenup.client.navigation.entries.bookEntries
import com.calypsan.listenup.client.navigation.entries.contributorEntries
import com.calypsan.listenup.client.navigation.entries.discoverEntries
import com.calypsan.listenup.client.navigation.entries.librarySetupEntry
import com.calypsan.listenup.client.navigation.entries.listeningHistoryEntry
import com.calypsan.listenup.client.navigation.entries.matchEntries
import com.calypsan.listenup.client.navigation.entries.notificationEntries
import com.calypsan.listenup.client.navigation.entries.profileEntries
import com.calypsan.listenup.client.navigation.entries.seriesEntries
import com.calypsan.listenup.client.navigation.entries.settingsEntries
import com.calypsan.listenup.client.navigation.entries.shelfEntries
import com.calypsan.listenup.client.navigation.entries.shellEntry
import com.calypsan.listenup.client.navigation.entries.signInAgainEntries
import com.calypsan.listenup.client.presentation.connection.ConnectionHealthViewModel
import com.calypsan.listenup.client.presentation.player.PartEdge
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import com.calypsan.listenup.client.presentation.profiles.DeviceScreens
import com.calypsan.listenup.client.presentation.startup.AppStartupViewModel
import com.calypsan.listenup.client.presentation.startup.LibraryReadiness
import com.calypsan.listenup.client.share.ShareTarget
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.profiles_device_phone
import listenup.composeapp.generated.resources.profiles_device_tablet
import listenup.composeapp.generated.resources.profiles_device_tv
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

private val logger = KotlinLogging.logger {}

/**
 * Initial mini-player clearance before the bar reports its first measurement; every bar now reports its own (the
 * phone bar and the tablet toolbar).
 */
private val DefaultNowPlayingFootprint = MiniBarHeight

/**
 * Root navigation composable for ListenUp Android app.
 *
 * Navigation priority:
 * 1. Pending invite deep link (shows invite registration)
 * 2. Auth state-driven routing (server setup → login → library)
 *
 * Navigation automatically adjusts when auth state changes.
 * Uses Navigation 3 stable for Android (will migrate to KMP when Desktop support needed).
 */
@Composable
fun ListenUpNavigation(
    authSession: AuthSession = koinInject(),
    deepLinkManager: DeepLinkManager = koinInject(),
    signInDecision: SignInDecision = koinInject(),
    deviceScreens: DeviceScreens,
) {
    // The process decides who is signed in at launch (ListenUp.onCreate); this joins that decision rather than
    // making a second one over a sign-in that may just have landed.
    DecideSignInWhileOnScreen(signInDecision)

    // Observe the pending share-link target (invite branch handled here, pre-auth, as before).
    val pendingTarget by deepLinkManager.pendingTarget.collectAsStateWithLifecycle()

    // Observe auth state changes
    val authState by authSession.authState.collectAsStateWithLifecycle()

    // Check for pending invite BEFORE auth state routing
    // This allows invite claiming even when already authenticated
    (pendingTarget as? ShareTarget.Invite)?.let { invite ->
        JoinNavigation(
            serverUrl = invite.serverUrl,
            inviteCode = invite.code,
            remoteUrl = invite.remoteUrl,
            onComplete = { deepLinkManager.consumeTarget() },
            onCancel = { deepLinkManager.consumeTarget() },
        )
        return
    }

    // Route to appropriate screen based on auth state
    // Capture to local val to enable smart casting (delegated properties can't be smart cast)
    val currentAuthState = authState

    // On a TV the person just signed in is greeted before their library opens.
    val welcome = remember { WelcomeHold() }
    if (currentAuthState is AuthState.NeedsLogin || (currentAuthState.isInShell && welcome.isCodeOnScreen)) {
        AndroidLoginNavigation(
            authSession = authSession,
            openRegistration = (currentAuthState as? AuthState.NeedsLogin)?.openRegistration == true,
            welcome = welcome,
        )
        return
    }

    // The shell states are defined once, by AuthState.isInShell — SessionLapsed renders the SAME
    // shell as Authenticated (M2/M3): library, downloads, playback of downloaded content all work.
    // Sharing one call site keeps the composition — and therefore the back stack — stable across
    // the lapse/re-auth transition.
    if (currentAuthState.isInShell) {
        ProvideDeviceProfiles(deviceScreens) { AuthenticatedNavigation(authSession) }
        return
    }

    // Pre-shell states, routed exhaustively so a new AuthState variant cannot land here unnoticed.
    when (currentAuthState) {
        AuthState.Initializing -> {
            // Show blank screen while determining auth state
            // Prevents flash of wrong screen on startup
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
            )
        }

        AuthState.NeedsServerUrl -> {
            AndroidServerSetupNavigation()
        }

        AuthState.CheckingServer -> {
            LoadingScreen()
        }

        AuthState.NeedsSetup -> {
            AndroidSetupNavigation(authSession)
        }

        is AuthState.PendingApproval -> {
            AndroidPendingApprovalNavigation(
                userId = currentAuthState.userId.value,
                email = currentAuthState.email,
            )
        }

        // Unreachable: these were routed above and returned. The branches stay for exhaustiveness, so
        // adding an AuthState variant still has to be routed here explicitly.
        is AuthState.NeedsLogin, is AuthState.Authenticated, is AuthState.SessionLapsed -> {}
    }
}

private val NavKey?.coversPlayer get() = this is DocumentViewer || this is PinSetup || this is DeviceCode

/** Lets every screen of the library reach the people it shares the device with. */
@Composable
internal fun ProvideDeviceProfiles(
    screens: DeviceScreens,
    users: UserRepository = koinInject(),
    device: DeviceContext = koinInject(),
    content: @Composable () -> Unit,
) {
    val user by remember(users) { users.observeCurrentUser() }.collectAsStateWithLifecycle(initialValue = null)
    val name = user?.run { firstName?.ifBlank { null } ?: displayName.trim().substringBefore(' ') }.orEmpty()
    val noun = deviceNoun(device)
    val profiles =
        remember(screens, name, noun) {
            DeviceProfiles(
                isShared = screens.isShared,
                firstName = name,
                device = noun,
                switchProfile = screens::switchProfile,
                signOut = screens::signOut,
                leaveToAdd = screens::leaveToAdd,
            )
        }
    CompositionLocalProvider(LocalDeviceProfiles provides profiles, content = content)
}

/** What to call this device in a sentence. */
@Composable
internal fun deviceNoun(device: DeviceContext): String =
    stringResource(
        when {
            device.isLeanback -> Res.string.profiles_device_tv
            device.type == DeviceType.Tablet -> Res.string.profiles_device_tablet
            else -> Res.string.profiles_device_phone
        },
    )

/** Signs out, as Settings does: a sign-out that can't finish is reported rather than ending the app. */
internal suspend fun signOut(
    logoutUseCase: LogoutUseCase,
    errorBus: ErrorBus,
) {
    suspendRunCatching { logoutUseCase() }.onFailure { error ->
        logger.error { "Sign-out did not finish: $error" }
        errorBus.emit(error)
    }
}

/**
 * What opens search for the words it is given. A television has a page for it, opened over Home once [showHome] has put
 * that in view; everywhere else it is a part of the shell, which hears of it through [requests].
 */
@Composable
private fun searchOpener(
    backStack: NavBackStack<NavKey>,
    requests: ShellSearchRequests,
    showHome: () -> Unit,
): (words: String) -> Unit {
    val hasSearchPage = LocalDeviceContext.current.isLeanback
    return { words ->
        if (hasSearchPage) {
            showHome()
            // Asked again, the new words take the place of the old ones.
            backStack.removeAll { it is TvSearch }
            backStack.add(TvSearch(words))
        } else {
            requests.request(words)
        }
    }
}

@Composable
private fun FollowLibrarySetup(
    readiness: LibraryReadiness,
    backStack: NavBackStack<NavKey>,
) {
    LaunchedEffect(readiness) { backStack.followLibrarySetup(readiness) }
}

/** Opens setting up a library for as long as [readiness] asks for one, in place of everything else. */
internal fun MutableList<NavKey>.followLibrarySetup(readiness: LibraryReadiness) {
    val next =
        when (readiness) {
            LibraryReadiness.NeedsSetup -> LibrarySetup

            // Somebody may have set it up elsewhere.
            LibraryReadiness.Ready, is LibraryReadiness.Populating -> if (LibrarySetup in this) Shell else return

            LibraryReadiness.Checking, LibraryReadiness.CheckFailed -> return
        }
    if (lastOrNull() == next) return
    clear()
    add(next)
}

/**
 * Navigation graph for authenticated users.
 *
 * Entry point: AppShell (contains bottom nav with Home, Library, Discover)
 *
 * Predictive back behavior:
 * - Root screen (Shell): onBack doesn't pop, allowing system back-to-home animation
 * - Detail screens: Slide animations for in-app navigation
 *
 * NowPlayingHost is overlaid on top of all navigation, providing:
 * - Floating mini player above bottom nav
 * - Full screen player that expands from mini player
 *
 * When user logs out, SettingsRepository clears auth tokens,
 * triggering automatic switch to UnauthenticatedNavigation.
 */
@Composable
private fun AuthenticatedNavigation(
    authSession: AuthSession,
    logoutUseCase: LogoutUseCase = koinInject(),
    syncRepository: SyncRepository = koinInject(),
    shortcutActionManager: ShortcutActionManager = koinInject(),
    homeRepository: HomeRepository = koinInject(),
    serverConfig: ServerConfig = koinInject(),
    serverChoice: ServerChoice = koinInject(),
    errorBus: ErrorBus = koinInject(),
) {
    val scope = rememberCoroutineScope()

    // One search-request channel for the `/` key and the launcher's Search shortcut alike.
    val searchRequests = remember { ShellSearchRequests() }

    // Screens holding an upload in flight or an unsaved edit raise a hold here; an outside
    // navigation (push tap, shared link, shortcut) lands on top of them instead of clearing the stack.
    val unsavedWork = remember { UnsavedWorkHolds() }

    // ViewModels for shortcut action handling
    val nowPlayingViewModel: PlayerViewModel = koinViewModel()
    val partViewModel: PlayingPartViewModel = koinViewModel()
    RestOverPlayingBook(nowPlayingViewModel, partViewModel)

    // Mini-player clearance: the bar is the producer of its own footprint, the detail screens
    // are the consumers via LocalNowPlayingInsets. The bar is "visible" (and thus reserves space)
    // only while a book is loaded (an error keeps it, gap 6) and the full-screen player is collapsed. We
    // latch the measured footprint so transient zero sizes during the slide-out animation don't collapse the inset.
    val playerState by nowPlayingViewModel.uiState.collectAsStateWithLifecycle()
    val playerExpanded by nowPlayingViewModel.expanded.collectAsStateWithLifecycle()
    var latchedFootprint by remember { mutableStateOf(DefaultNowPlayingFootprint) }

    // AppStartupViewModel holds the library-setup check result across Activity re-creations.
    // This prevents the loading screen from reappearing on every config change or short
    // foreground resume. The ViewModel lives in the Activity's ViewModelStore, so it is only
    // discarded on process death (true cold start).
    val startupViewModel: AppStartupViewModel = koinViewModel()
    // One authoritative readiness state drives every onboarding gate below — no more juggling
    // isChecking/needsLibrarySetup/checkResolved/setupCheckFailed/isServerScanning across three sites.
    val readiness by startupViewModel.readiness.collectAsStateWithLifecycle()

    // Hoist navigation state above the isChecking check so it survives loading periods.
    // rememberNavBackStack persists across configuration changes and process death
    // (rubric §Navigation rule); the back stack survives when isChecking toggles,
    // preventing navigation position from being lost on app resume.
    val backStack = rememberNavBackStack(Shell)
    // The PDF reader carries its own player, and a PIN and a TV's sign-in need the room, so the mini-player gives way to both.
    val isReaderShowing = backStack.lastOrNull().coversPlayer
    val barVisible =
        isMiniPlayerShown(
            isBookLoaded = playerState is PlayerUiState.Loaded,
            isNowPlayingExpanded = playerExpanded,
            isReaderShowing = isReaderShowing,
        )

    // On a TV whoever signs in again with their phone is greeted before the page goes.
    val welcome = remember { WelcomeHold() }
    CloseSignInOnceSignedIn(authSession, backStack, welcome)

    // Track shell tab state here so it survives navigation to detail screens
    var currentShellDestination by rememberSaveable(stateSaver = shellDestinationSaver) {
        mutableStateOf<ShellDestination>(ShellDestination.Home)
    }

    // Navigate to LibrarySetup the moment readiness resolves to "needs setup", and away once it no longer does.
    FollowLibrarySetup(readiness, backStack)

    // Track profile refresh - incremented when profile is updated to trigger refresh
    var profileRefreshKey by rememberSaveable { mutableIntStateOf(0) }

    // App-wide snackbar state - provided to all screens via CompositionLocal
    val snackbarHostState = remember { SnackbarHostState() }

    // Outlives every entry, deliberately: the screen that owns the selection and the editor that
    // consumes it are never composed at the same time.
    val pendingSelectionExit = remember { PendingSelectionExit() }

    // Hoisted sign-out action shared by shell and settings entries. Delegates to LogoutUseCase —
    // the single sign-out choke point (engine stop, RPC invalidation, library-data + pending-op
    // clear, token clear, user clear) — so this nav-level action can't drift from what Settings'
    // own sign-out does.

    val openSearch = searchOpener(backStack, searchRequests) { currentShellDestination = ShellDestination.Home }

    val shell =
        ShellWiring(
            currentDestination = { currentShellDestination },
            onDestinationChange = { currentShellDestination = it },
            readiness = { readiness },
            onSignOut = { scope.launch { signOut(logoutUseCase, errorBus) } },
            onOpenSearch = openSearch,
            holdsUnsavedWork = { unsavedWork.isHeld },
        )
    val tvRoutes =
        TvRoutes(backStack = backStack, shell = shell, player = nowPlayingViewModel, parts = partViewModel)

    ShareLinkEffect(
        serverConfig = serverConfig,
        backStack = backStack,
        snackbarHostState = snackbarHostState,
        holdsUnsavedWork = { unsavedWork.isHeld },
        collapseNowPlaying = nowPlayingViewModel::collapse,
    )

    ShortcutActionEffect(
        shortcutActionManager = shortcutActionManager,
        homeRepository = homeRepository,
        nowPlayingViewModel = nowPlayingViewModel,
        backStack = backStack,
        onSelectShellDestination = { currentShellDestination = it },
        onOpenSearch = openSearch,
        holdsUnsavedWork = { unsavedWork.isHeld },
    )

    // The lock on every book card: one admin-gated set for the whole app (empty for members).
    ProvideRestrictedBookIds {
        // Wrap navigation with NowPlayingHost for persistent mini player.
        // ProvideNowPlayingInsets publishes the mini-player clearance to every detail screen below,
        // so NavDisplay content can pad itself clear of the floating bar (the bar measures itself inside
        // AuthenticatedNavOverlays and latches its footprint back up here).
        // One morph progress for the player host and the shell's bar and navigation bar, which live on either side of
        // NavDisplay; the host animates it toward the shared destination.
        ProvideNowPlayingInsets(barVisible = barVisible, latchedFootprint = latchedFootprint) {
            CompositionLocalProvider(
                LocalPlayerMorph provides rememberPlayerMorph(nowPlayingViewModel),
                LocalSnackbarHostState provides snackbarHostState,
                LocalStandingOffer provides viewModel { StandingOffer() },
                LocalUnsavedWorkHolds provides unsavedWork,
                LocalTvRoutes provides tvRoutes,
                LocalPlayerPart provides rememberPlayerPart(partViewModel),
            ) {
                LibrarySurface(tvRoutes, searchRequests) {
                    LibraryPages(
                        backStack = backStack,
                        entries =
                            authenticatedNavEntries(
                                backStack = backStack,
                                shell = shell,
                                nowPlayingViewModel = nowPlayingViewModel,
                                startupViewModel = startupViewModel,
                                scope = scope,
                                syncRepository = syncRepository,
                                signInAgain = {
                                    signInAgainEntries(
                                        backStack = backStack,
                                        authSession = authSession,
                                        welcome = welcome,
                                        onChangeServer = serverChoice::begin,
                                    )
                                },
                                profileRefreshKey = profileRefreshKey,
                                onProfileRefreshed = { profileRefreshKey++ },
                                homeRepository = homeRepository,
                                snackbarHostState = snackbarHostState,
                                pendingSelectionExit = pendingSelectionExit,
                            ),
                    )

                    AuthenticatedNavOverlays(
                        backStack = backStack,
                        shell = shell,
                        snackbarHostState = snackbarHostState,
                        nowPlayingViewModel = nowPlayingViewModel,
                        partViewModel = partViewModel,
                        onRetryLibrarySetupCheck = { startupViewModel.retryLibrarySetupCheck() },
                        onBarFootprintChanged = { measured ->
                            latchedFootprint = latchFootprint(latchedFootprint, measured, barVisible)
                        },
                    )
                }
            }
        }
    }
}

/** Every page of the library, one over the other, with what stands over all of them but under the player. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun LibraryPages(
    backStack: NavBackStack<NavKey>,
    entries: (NavKey) -> NavEntry<NavKey>,
) {
    // Hero transitions: the layout must enclose BOTH halves of every shared pair, so it
    // wraps NavDisplay only. AuthenticatedNavOverlays stays outside deliberately — the
    // now-playing bar is not an entry, and a cover flying past it should pass under it.
    val transitions = rememberScreenTransitions()
    // Under the player, which covers it when it opens.
    UnderStandingOffer(backStack) {
        SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalHeroTransitionScope provides this) {
                NavDisplay(
                    backStack = backStack,
                    sharedTransitionScope = this@SharedTransitionLayout,
                    entryDecorators =
                        [
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator(),
                        ],
                    sceneStrategies = rememberSceneStrategies(),
                    // Only handle back if we're not at root - at size 1 the system's back-to-home
                    // animation takes over.
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
                    transitionSpec = { transitions.push() },
                    popTransitionSpec = { transitions.pop() },
                    predictivePopTransitionSpec = { edge -> transitions.predictivePop(edge) },
                    entryProvider = entries,
                )
            }
        }
    }
}

/**
 * From the two-pane width a book opened from a series or contributor sits beside it; below that (and for every other
 * stack) the single pane. A television shows one page at a time, whatever its width.
 */
@Composable
private fun rememberSceneStrategies(): List<SceneStrategy<NavKey>> =
    if (tvRoutes() == null) [rememberListDetailSceneStrategy()] else []

/** What every screen of the library sits in: the keyboard's shortcuts, and the question about signing a device in. */
@Composable
private fun LibrarySurface(
    routes: TvRoutes,
    searchRequests: ShellSearchRequests,
    screens: @Composable BoxScope.() -> Unit,
) {
    val nowPlayingViewModel = routes.player
    val partViewModel = routes.parts
    val backStack = routes.backStack
    ApproveDeviceHost(backStack, thisDevice = deviceNoun(koinInject())) {
        AppKeyboardShortcuts(nowPlayingViewModel, backStack, searchRequests) {
            if (LocalDeviceContext.current.isLeanback) {
                val player by nowPlayingViewModel.uiState.collectAsStateWithLifecycle()
                TvMediaKeys(
                    book = player as? PlayerUiState.Loaded,
                    onSkip = { forward ->
                        if (forward) nowPlayingViewModel.skipForward() else nowPlayingViewModel.skipBack()
                    },
                    endReached = { forward ->
                        val part = partViewModel.uiState.value.part
                        val edge = partViewModel.endReachedBySkip(isForward = forward)
                        if (part == null || edge == null) {
                            null
                        } else {
                            // The open player goes on to the page that says so.
                            val isOnScreen = edge == PartEdge.End && nowPlayingViewModel.expanded.value
                            TvEndReached(part.name, edge, isOnScreen = isOnScreen)
                        }
                    },
                    content = screens,
                )
            } else {
                screens()
            }
        }
    }
}

/** A television's [page] under the connection banner. Everything else has the banner over the page. */
@Composable
private fun AboveTvPage(
    top: NavKey?,
    page: @Composable () -> Unit,
) {
    val routes = tvRoutes()
    if (routes == null) {
        page()
        return
    }
    val connection: ConnectionHealthViewModel = koinViewModel()
    val state by connection.state.collectAsStateWithLifecycle()
    val isPlayerOpen by routes.player.expanded.collectAsStateWithLifecycle()
    UnderTvBanner(
        state = state,
        isCovered = isPlayerOpen || !showsConnectionBannerOver(top),
        onSignIn = connection::signIn,
        onDismiss = connection::dismiss,
        page = page,
    )
}

/**
 * [screens] with the standing offer over them, but not over the sign-in form or the PIN's, which need the whole screen, nor
 * over the reader, which shows it itself.
 */
@Composable
private fun UnderStandingOffer(
    backStack: NavBackStack<NavKey>,
    screens: @Composable () -> Unit,
) {
    val top = backStack.lastOrNull()
    AboveTvPage(top) {
        StandingOfferArea(isShellUp = top == Shell, isAllowed = top != Login && !top.coversPlayer, screens = screens)
    }
}

/**
 * Closes the sign-in the connection banner or the player opened once the session is restored and [welcome] has let go,
 * landing the user back exactly where they left off.
 */
@Composable
private fun CloseSignInOnceSignedIn(
    authSession: AuthSession,
    backStack: NavBackStack<NavKey>,
    welcome: WelcomeHold,
) {
    val currentAuthState by authSession.authState.collectAsStateWithLifecycle()
    LaunchedEffect(currentAuthState, welcome.isCodeOnScreen) {
        if (currentAuthState is AuthState.Authenticated && !welcome.isCodeOnScreen) backStack.closeSignIn()
    }
}

/**
 * The shell's live wiring, read lazily so tab and readiness changes recompose the Shell entry
 * (NavDisplay won't re-invoke the entry builder).
 */
internal data class ShellWiring(
    val currentDestination: () -> ShellDestination,
    val onDestinationChange: (ShellDestination) -> Unit,
    val readiness: () -> LibraryReadiness,
    val onSignOut: () -> Unit,
    val onOpenSearch: (words: String) -> Unit,
    val holdsUnsavedWork: () -> Boolean,
)

/**
 * Builds the [entryProvider] block for all authenticated navigation destinations.
 *
 * Extracted from [AuthenticatedNavigation] to keep the orchestrator within complexity budget.
 * All parameters are passed verbatim; no logic lives here beyond wiring entries to their
 * extension functions.
 */
private fun authenticatedNavEntries(
    backStack: NavBackStack<NavKey>,
    shell: ShellWiring,
    nowPlayingViewModel: PlayerViewModel,
    startupViewModel: AppStartupViewModel,
    scope: CoroutineScope,
    syncRepository: SyncRepository,
    signInAgain: EntryProviderScope<NavKey>.() -> Unit,
    profileRefreshKey: Int,
    onProfileRefreshed: () -> Unit,
    homeRepository: HomeRepository,
    snackbarHostState: SnackbarHostState,
    pendingSelectionExit: PendingSelectionExit,
) = entryProvider {
    shellEntry(
        backStack = backStack,
        shell = shell,
        nowPlayingViewModel = nowPlayingViewModel,
        onContinueToPartialLibrary = startupViewModel::onContinueToPartialLibrary,
        onRetryLibraryCheck = startupViewModel::retryLibrarySetupCheck,
        pendingSelectionExit = pendingSelectionExit,
    )
    librarySetupEntry(
        backStack = backStack,
        scope = scope,
        syncRepository = syncRepository,
        readiness = shell.readiness,
        onTryAgain = startupViewModel::retryLibrarySetupCheck,
        onSetupComplete = startupViewModel::onLibrarySetupComplete,
        onSignOut = shell.onSignOut,
    )
    destinationEntries(
        backStack = backStack,
        scope = scope,
        snackbarHostState = snackbarHostState,
        pendingSelectionExit = pendingSelectionExit,
        profileRefreshKey = profileRefreshKey,
        onProfileRefreshed = onProfileRefreshed,
        onNotificationAction =
            shortcutActionDispatcher(
                scope = scope,
                homeRepository = homeRepository,
                nowPlayingViewModel = nowPlayingViewModel,
                backStack = backStack,
                onSelectShellDestination = shell.onDestinationChange,
                onOpenSearch = shell.onOpenSearch,
                holdsUnsavedWork = shell.holdsUnsavedWork,
            ),
        onPlayBook = { bookId -> nowPlayingViewModel.playBook(BookId(bookId)) },
        onOpenLibrary = {
            shell.onDestinationChange(ShellDestination.Library)
            backStack.popBackTo(Shell)
        },
    )
    signInAgain()
}

/**
 * Every screen pushed above the shell — each [Route] a tap, a link or a notification can open.
 *
 * Split from [authenticatedNavEntries] so the set is reachable without the shell's live
 * ViewModels: `DestinationEntriesTest` asks it for every [Route] and fails on any that would reach
 * the provider's "Unknown screen" fallback, which is a crash on the device the moment it is opened.
 */
internal fun EntryProviderScope<NavKey>.destinationEntries(
    backStack: NavBackStack<NavKey>,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
    pendingSelectionExit: PendingSelectionExit,
    profileRefreshKey: Int,
    onProfileRefreshed: () -> Unit,
    onNotificationAction: (ShortcutAction) -> Unit,
    onPlayBook: (String) -> Unit,
    onOpenLibrary: () -> Unit,
) {
    bookEntries(
        backStack = backStack,
        scope = scope,
        snackbarHostState = snackbarHostState,
        pendingSelectionExit = pendingSelectionExit,
    )
    seriesEntries(
        backStack = backStack,
        scope = scope,
        snackbarHostState = snackbarHostState,
        onPlayBook = onPlayBook,
    )
    contributorEntries(backStack)
    matchEntries(backStack)
    adminEntries(backStack)
    profileEntries(
        backStack = backStack,
        profileRefreshKey = profileRefreshKey,
        onProfileRefreshed = onProfileRefreshed,
        scope = scope,
        snackbarHostState = snackbarHostState,
    )
    listeningHistoryEntry(backStack = backStack, onOpenLibrary = onOpenLibrary)
    shelfEntries(backStack)
    discoverEntries(backStack)
    notificationEntries(backStack = backStack, onAction = onNotificationAction)
    entry<TvSearch> { page -> tvRoutes()?.let { TvSearchEntry(routes = it, page = page) } }
    settingsEntries(
        backStack = backStack,
        scope = scope,
        snackbarHostState = snackbarHostState,
    )
}

/**
 * Overlays rendered inside the authenticated [Box]: the NowPlaying host, the app-wide snackbar,
 * and the single readiness gate that covers non-shell startup states.
 *
 * Extracted from [AuthenticatedNavigation] to keep the orchestrator within complexity budget.
 */
@Composable
private fun BoxScope.AuthenticatedNavOverlays(
    backStack: NavBackStack<NavKey>,
    shell: ShellWiring,
    snackbarHostState: SnackbarHostState,
    nowPlayingViewModel: PlayerViewModel,
    partViewModel: PlayingPartViewModel,
    onRetryLibrarySetupCheck: () -> Unit,
    onBarFootprintChanged: (Dp) -> Unit,
    syncRepository: SyncRepository = koinInject(),
) {
    val scope = rememberCoroutineScope()
    // A reader opened from Now Playing returns to it when it is left, as iOS's reader over Now Playing does.
    val top = backStack.lastOrNull()
    var previousStack by remember { mutableStateOf(backStack.toList()) }
    LaunchedEffect(top) {
        val currentStack = backStack.toList()
        if (reexpandsNowPlaying(previous = previousStack, current = currentStack)) nowPlayingViewModel.expand()
        previousStack = currentStack
    }

    // Now Playing overlay - persistent across all navigation
    // Position adjusts based on whether bottom nav is visible (Shell vs detail screens)
    // Also animates up when snackbar is visible
    // Pass viewModel explicitly to ensure NowPlayingHost shares the same instance
    // as NowPlayingBar in AppShell - prevents state divergence between screens
    val onNavigateToContributor: (String) -> Unit = { backStack.add(ContributorDetail(it)) }
    val isLeanback = LocalDeviceContext.current.isLeanback
    val navigation = remember(backStack, isLeanback) { backStack.playerNavigation(isLeanback) }
    val tvRoutes = tvRoutes()
    if (tvRoutes != null) {
        TvNowPlayingHost(
            showsPlayerItself = tvRoutes.showsPlayerItself(),
            isReaderShowing = top.coversPlayer,
            onNavigateToContributor = onNavigateToContributor,
            navigation = navigation,
            onOpenHome = tvRoutes::openHome,
            viewModel = nowPlayingViewModel,
            parts = tvRoutes.parts,
            onBarFootprintChanged = onBarFootprintChanged,
        )
    } else {
        NowPlayingHost(
            isShellShowing = top == Shell,
            isReaderShowing = top.coversPlayer,
            snackbarHostState = snackbarHostState,
            onNavigateToSeries = { seriesId -> backStack.add(SeriesDetail(seriesId)) },
            onNavigateToContributor = onNavigateToContributor,
            navigation = navigation,
            viewModel = nowPlayingViewModel,
            parts = partViewModel,
            onBarFootprintChanged = onBarFootprintChanged,
        )
    }

    // App-wide snackbar, and every error reported anywhere: above whichever entry is up, so none is lost with the
    // shell when a screen is pushed over it. The mini player moves up while it shows.
    AppMessages(
        snackbarHostState = snackbarHostState,
        onReconnect = { scope.launch { syncRepository.connectRealtime() } },
        modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp),
    )

    // Shell-level connection-health banner: session lapse, contract skew.
    val connectionHealthViewModel: ConnectionHealthViewModel = koinViewModel()
    val connectionHealth by connectionHealthViewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        connectionHealthViewModel.events.collect { event ->
            when (event) {
                ConnectionHealthViewModel.Event.NavigateToSignIn -> {
                    nowPlayingViewModel.collapse()
                    backStack.openSignIn(isLeanback)
                }
            }
        }
    }
    // A television has it above the page (AboveTvPage), where it covers nothing.
    if (tvRoutes == null && showsConnectionBannerOver(top)) {
        ConnectionHealthBanner(
            state = connectionHealth,
            onSignIn = connectionHealthViewModel::signIn,
            onDismiss = connectionHealthViewModel::dismiss,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }

    // Single readiness gate for the non-shell startup states. Populating is handled inside the
    // Shell entry above (so the shell never mounts during import); everything else is covered
    // here by one `when`. The overlays use an OPAQUE surface because they sit on top of the
    // default `Shell` back-stack entry, and FullScreenLoadingIndicator is transparent by itself
    // — without a background the shell flashes through (the "shell flash before the picker").
    when (shell.readiness()) {
        LibraryReadiness.Checking -> {
            FullScreenLoadingIndicator(modifier = Modifier.background(MaterialTheme.colorScheme.surface))
        }

        LibraryReadiness.NeedsSetup -> {
            // Bridge the gap until the LaunchedEffect above swaps the back stack to LibrarySetup;
            // once it has, the wizard renders and no overlay is needed.
            if (backStack.lastOrNull() != LibrarySetup) {
                FullScreenLoadingIndicator(modifier = Modifier.background(MaterialTheme.colorScheme.surface))
            }
        }

        LibraryReadiness.CheckFailed -> {
            // Honest over silent: surface a retryable error instead of an empty Shell. A TV says it in the library's
            // place (TvLibraryGate), because a remote would still work whatever this lay over.
            if (tvRoutes == null) SetupCheckFailedScreen(onRetry = onRetryLibrarySetupCheck)
        }

        // Populating renders inside the Shell entry; Ready shows the shell — no overlay for either.
        is LibraryReadiness.Populating, LibraryReadiness.Ready -> {}
    }
}
