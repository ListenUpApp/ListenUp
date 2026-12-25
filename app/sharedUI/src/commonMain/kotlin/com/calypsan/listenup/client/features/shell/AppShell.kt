package com.calypsan.listenup.client.features.shell

import com.calypsan.listenup.client.design.components.ProfileMenuEntry
import com.calypsan.listenup.client.features.shell.components.NavigationRailWidth
import com.calypsan.listenup.client.design.components.standingOfferClearance
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import com.calypsan.listenup.client.design.LocalCompositionProbe
import com.calypsan.listenup.client.features.nowplaying.morph.morphNavigationSlide
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.calypsan.listenup.client.design.components.ListenUpDestructiveDialog
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.domain.model.SyncState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.SyncStatusRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.features.shell.components.AppHeader
import com.calypsan.listenup.client.features.shell.components.AppHeaderSlot
import com.calypsan.listenup.client.features.shell.components.AppNavigationSuite
import com.calypsan.listenup.client.presentation.admin.InboxBadgeViewModel
import com.calypsan.listenup.client.presentation.search.SearchNavAction
import com.calypsan.listenup.client.features.search.SearchResultsOverlay
import com.calypsan.listenup.client.presentation.notifications.NotificationBellViewModel
import com.calypsan.listenup.client.presentation.search.SearchViewModel
import com.calypsan.listenup.client.presentation.search.SearchUiState
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import androidx.compose.runtime.saveable.rememberSaveable
import com.calypsan.listenup.client.presentation.sync.SyncIndicatorUiEvent
import com.calypsan.listenup.client.presentation.sync.SyncIndicatorViewModel
import com.calypsan.listenup.client.features.permission.rememberPostNotificationsPermission
import com.calypsan.listenup.client.features.shell.components.SignOutConfirmationHost
import com.calypsan.listenup.client.features.shell.components.rememberSignOutConfirmation
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.shell_library_changed
import listenup.composeapp.generated.resources.shell_the_servers_library_has_changed

private val logger = KotlinLogging.logger {}

/**
 * Main app shell providing persistent navigation frame.
 *
 * Contains:
 * - Top bar with collapsible search, sync indicator, user avatar
 * - Content area switching between Home, Library, Discover
 * - Reserved slot for future Now Playing bar
 * - Bottom navigation bar (compact), navigation rail (medium), or drawer (expanded)
 *
 * The shell is platform-agnostic. Content for each destination is provided via lambdas,
 * allowing platform-specific navigation to supply the actual screen implementations.
 *
 * @param currentDestination Current bottom nav tab (state lifted to survive navigation)
 * @param onDestinationChange Callback when bottom nav tab changes
 * @param onBookClick Callback when a book is clicked (navigates to detail)
 * @param onSeriesClick Callback when a series is clicked (navigates to detail)
 * @param onContributorClick Callback when a contributor is clicked (author or narrator)
 * @param onTagClick Callback when a tag is clicked (tag id, tag name)
 * @param onAdminClick Callback when administration is clicked (only shown for admin users)
 * @param onSettingsClick Callback when settings is clicked
 * @param onNotificationsClick Callback when the header's notification bell is clicked
 * @param onSignOut Signs out, once the user has confirmed the shell's sign-out question
 * @param onUserProfileClick Callback when a user profile is clicked
 * @param homeContent Content composable for Home destination: the insets, the header slot, and the ways to open
 *   Library and Discover
 * @param libraryContent Content composable for Library destination
 * @param discoverContent Content composable for Discover destination
 * @param searchRequests Asks from outside the shell (the `/` keyboard shortcut) to open search and
 *   put the cursor in its field.
 * @param profileEntry The avatar menu's row about the people on this device, or null for none.
 */
@Suppress("LongMethod", "LongParameterList", "CyclomaticComplexMethod", "CognitiveComplexMethod")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    currentDestination: ShellDestination,
    onDestinationChange: (ShellDestination) -> Unit,
    onBookClick: (String) -> Unit,
    onSeriesClick: (String) -> Unit,
    onContributorClick: (String) -> Unit,
    onTagClick: (String, String) -> Unit,
    onAdminClick: (() -> Unit)? = null,
    onSettingsClick: () -> Unit,
    onNotificationsClick: () -> Unit,
    onSignOut: () -> Unit,
    onUserProfileClick: (userId: String) -> Unit,
    homeContent: @Composable (
        PaddingValues,
        appHeader: AppHeaderSlot,
        onNavigateToLibrary: () -> Unit,
        onNavigateToDiscover: () -> Unit,
    ) -> Unit,
    libraryContent: @Composable (PaddingValues, appHeader: AppHeaderSlot) -> Unit,
    nowPlayingContent: @Composable () -> Unit = {},
    discoverContent: @Composable (PaddingValues, appHeader: AppHeaderSlot) -> Unit,
    searchRequests: Flow<Unit> = emptyFlow(),
    profileEntry: ProfileMenuEntry? = null,
) {
    // Inject dependencies
    val syncRepository: SyncRepository = koinInject()
    val userRepository: UserRepository = koinInject()
    val syncStatusRepository: SyncStatusRepository = koinInject()
    val authSession: AuthSession = koinInject()
    val searchViewModel: SearchViewModel = koinViewModel()
    val syncIndicatorViewModel: SyncIndicatorViewModel = koinViewModel()
    val notificationBellViewModel: NotificationBellViewModel = koinViewModel()
    val inboxBadgeViewModel: InboxBadgeViewModel = koinViewModel()

    // Request POST_NOTIFICATIONS once at the post-auth entry point. The composable is
    // fire-and-forget: it prompts exactly once per session and has no effect on playback
    // regardless of whether the user grants or denies.
    rememberPostNotificationsPermission()

    // Trigger sync on shell entry (not just when Library is visible)
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        val isAuthenticated = authSession.getAccessToken() != null
        val lastSyncTime = syncStatusRepository.getLastSyncTime()
        if (isAuthenticated && lastSyncTime == null) {
            val _ = syncRepository.sync()
        } else if (isAuthenticated) {
            // Already synced before — just reconnect the firehose and delta sync
            syncRepository.connectRealtime()
        }
    }

    // Fetch user data if missing from database but authenticated
    LaunchedEffect(Unit) {
        val hasTokens = authSession.getAccessToken() != null
        val existingUser = userRepository.getCurrentUser()

        if (hasTokens && existingUser == null) {
            logger.info { "User data missing but authenticated, fetching from server..." }
            val _ = userRepository.refreshCurrentUser()
        }
    }

    // Collect reactive state - use collectAsState for multiplatform compatibility
    val syncState by syncRepository.syncState.collectAsStateWithLifecycle()
    // Remembered: a flow built in composition is a new flow on every recomposition, and collecting
    // a new flow re-subscribes the Room query each time.
    val currentUserFlow = remember(userRepository) { userRepository.observeCurrentUser() }
    val user by currentUserFlow.collectAsStateWithLifecycle(initialValue = null)
    // Held as a State and read only inside the search subtree — the header's field and the results
    // overlay — so a keystroke recomposes those, not the shell around them.
    val searchState = searchViewModel.state.collectAsStateWithLifecycle()
    val searchQuery = remember(searchState) { derivedStateOf { searchState.value.query } }
    val syncIndicatorState by syncIndicatorViewModel.state.collectAsStateWithLifecycle()
    val isSyncDetailsExpanded by syncIndicatorViewModel.expanded.collectAsStateWithLifecycle()
    val unreadNotificationCount by notificationBellViewModel.unreadCount.collectAsStateWithLifecycle()
    val heldBookCount by inboxBadgeViewModel.heldCount.collectAsStateWithLifecycle()

    // Search overlay expansion lives in the UI — purely presentational state.
    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }

    // The single way search closes: collapse the overlay and clear the query. Shared by the header
    // back arrow, the overlay's own back affordance, and the system back gesture below.
    val collapseSearch: () -> Unit = {
        isSearchExpanded = false
        searchViewModel.clearQuery()
    }

    // Each request from outside (the `/` shortcut) opens search and moves the cursor into its field,
    // even when it is already open and focus has wandered. The field clears the request once focused.
    var isSearchFocusRequested by remember { mutableStateOf(false) }
    LaunchedEffect(searchRequests) {
        searchRequests.collect {
            isSearchExpanded = true
            isSearchFocusRequested = true
        }
    }

    // The search overlay is a full-screen layer over the shell, not a nav-stack entry, so the system
    // back gesture would otherwise fall through to the shell root and exit the app. While search is
    // open, intercept back to close it instead.
    PlatformBackHandler(enabled = isSearchExpanded) { collapseSearch() }

    // Handle search navigation: collapse the overlay and clear the query before navigating away.
    LaunchedEffect(searchViewModel) {
        searchViewModel.navActions.collect { action ->
            collapseSearch()
            when (action) {
                is SearchNavAction.NavigateToBook -> onBookClick(action.bookId)
                is SearchNavAction.NavigateToContributor -> onContributorClick(action.contributorId)
                is SearchNavAction.NavigateToSeries -> onSeriesClick(action.seriesId)
                is SearchNavAction.NavigateToTag -> onTagClick(action.tagId, action.tagName)
            }
        }
    }

    // Local UI state
    var isAvatarMenuExpanded by remember { mutableStateOf(false) }

    // Every sign-out in the shell — the rail's Logout and the avatar menu's "Sign out" — asks this
    // one question first; neither signs out directly.
    val signOutConfirmation = rememberSignOutConfirmation()
    SignOutConfirmationHost(signOutConfirmation, onSignOut = onSignOut)

    // Library mismatch dialog state
    var libraryMismatchToShow by remember { mutableStateOf<SyncState.LibraryMismatch?>(null) }

    // Detect library mismatch from sync state
    LaunchedEffect(syncState) {
        if (syncState is SyncState.LibraryMismatch) {
            libraryMismatchToShow = syncState as SyncState.LibraryMismatch
        }
    }

    // Library mismatch dialog
    libraryMismatchToShow?.let { mismatch ->
        ListenUpDestructiveDialog(
            onDismissRequest = { libraryMismatchToShow = null },
            title = stringResource(Res.string.shell_library_changed),
            text =
                if (mismatch.hasPendingChanges) {
                    stringResource(Res.string.shell_the_servers_library_has_changed) +
                        "Would you like to resync with the new library?"
                } else {
                    "The server's library has changed. Your local data will be refreshed to match."
                },
            confirmText = if (mismatch.hasPendingChanges) "Discard & Resync" else "Resync",
            onConfirm = {
                libraryMismatchToShow = null
                scope.launch {
                    val _ = syncRepository.resetForNewLibrary(mismatch.actualLibraryId)
                }
            },
            dismissText = stringResource(Res.string.common_cancel),
            onDismiss = { libraryMismatchToShow = null },
        )
    }

    // Adaptive navigation surface for the current window size.
    val navType = shellNavType(currentWindowAdaptiveInfoV2().windowSizeClass)

    // The custom header that screens place at the top of their own scroll, so it scrolls away with
    // content. The shell binds the trailing actions; the screen supplies the leading hero.
    val appHeader: AppHeaderSlot = { leadingContent ->
        AppHeader(
            leadingContent = leadingContent,
            syncState = syncState,
            user = user,
            isSearchExpanded = isSearchExpanded,
            isSearchFocusRequested = isSearchFocusRequested,
            onSearchFocusRequestHandled = { isSearchFocusRequested = false },
            searchQuery = searchQuery.value,
            onSearchExpandedChange = { expanded ->
                if (expanded) isSearchExpanded = true else collapseSearch()
            },
            onSearchQueryChange = { query ->
                searchViewModel.onQueryChanged(query)
            },
            isAvatarMenuExpanded = isAvatarMenuExpanded,
            onAvatarMenuExpandedChange = { isAvatarMenuExpanded = it },
            onAdminClick = onAdminClick,
            onSettingsClick = onSettingsClick,
            onSignOutClick = signOutConfirmation::request,
            profileEntry = profileEntry,
            onMyProfileClick = { user?.run { onUserProfileClick(id.value) } },
            unreadNotificationCount = unreadNotificationCount,
            onNotificationsClick = onNotificationsClick,
            onSyncIndicatorClick = { syncIndicatorViewModel.toggleExpanded() },
            isSyncDetailsExpanded = isSyncDetailsExpanded,
            syncIndicatorUiState = syncIndicatorState,
            onRetryOperation = { id ->
                syncIndicatorViewModel.onEvent(SyncIndicatorUiEvent.RetryOperation(id))
            },
            onDismissOperation = { id ->
                syncIndicatorViewModel.onEvent(SyncIndicatorUiEvent.DismissOperation(id))
            },
            onRetryAll = {
                syncIndicatorViewModel.onEvent(SyncIndicatorUiEvent.RetryAll)
            },
            onDismissAll = {
                syncIndicatorViewModel.onEvent(SyncIndicatorUiEvent.DismissAll)
            },
            onSyncDetailsDismiss = { syncIndicatorViewModel.toggleExpanded() },
            showAvatarLabel = false,
        )
    }

    // A link on one tab can open another somewhere other than its top (spec §6.4).
    val currentOnDestinationChange by rememberUpdatedState(onDestinationChange)
    val landings = remember { ShellLandings { currentOnDestinationChange(it) } }

    // Common content configuration
    val shellContent: @Composable (PaddingValues) -> Unit = { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            // The current tab, faded through on a switch; each tab keeps its state while hidden.
            ShellTabContent(currentDestination = currentDestination) { destination ->
                when (destination) {
                    ShellDestination.Home -> {
                        homeContent(
                            padding,
                            appHeader,
                            { onDestinationChange(ShellDestination.Library) },
                            { onDestinationChange(ShellDestination.Discover) },
                        )
                    }

                    ShellDestination.Library -> {
                        libraryContent(padding, appHeader)
                    }

                    ShellDestination.Discover -> {
                        discoverContent(padding, appHeader)
                    }
                }
            }

            // Search results overlay (floats above content when search is active)
            SearchResultsOverlayHost(
                state = { searchState.value },
                isExpanded = isSearchExpanded,
                onClose = collapseSearch,
                onResultClick = { hit ->
                    searchViewModel.onResultClicked(hit)
                },
                onTypeFilterToggle = { type ->
                    searchViewModel.toggleTypeFilter(type)
                },
                onClearTypeFilters = {
                    searchViewModel.clearTypeFilters()
                },
                onRetry = searchViewModel::retry,
                // The keyboard is up whenever this is: lift the results above it. The scaffold's
                // padding already clears the bottom bar, so only the rest of the keyboard is added.
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        .imePadding(),
            )
        }
    }

    val landingContent: @Composable (PaddingValues) -> Unit = { padding ->
        CompositionLocalProvider(LocalShellLandings provides landings) { shellContent(padding) }
    }

    if (navType == ShellNavType.BottomBar) {
        // Phone layout: bottom navigation, mini-player stacked above it.
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            bottomBar = {
                ShellBottomBar(nowPlayingContent = nowPlayingContent) {
                    AppNavigationSuite(
                        navType = navType,
                        currentDestination = currentDestination,
                        onDestinationSelected = onDestinationChange,
                        onSignOutRequest = signOutConfirmation::request,
                        libraryBadgeCount = heldBookCount,
                        modifier = Modifier.morphNavigationSlide(),
                    )
                }
            },
            content = landingContent,
        )
    } else {
        // Tablet / desktop layout: wide rail beside the content pane.
        // The mini-player is NOT rendered here — on these widths NowPlayingHost floats a
        // root-level NowPlayingToolbar beside the rail, so adding nowPlayingContent() would
        // double it. The content pane clears that toolbar instead (railContentInsets).
        val standing = LocalStandingOffer.current
        DisposableEffect(standing) {
            standing?.shellRailWidth = NavigationRailWidth
            onDispose { standing?.shellRailWidth = 0.dp }
        }
        Row(modifier = Modifier.fillMaxSize()) {
            AppNavigationSuite(
                navType = navType,
                currentDestination = currentDestination,
                onDestinationSelected = onDestinationChange,
                onSignOutRequest = signOutConfirmation::request,
                libraryBadgeCount = heldBookCount,
            )
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = Color.Transparent,
                contentWindowInsets = railContentInsets(),
                content = landingContent,
            )
        }
    }
}

/**
 * The results overlay, reading search state itself so each keystroke and each batch of results
 * recomposes the overlay alone rather than the shell content it floats over.
 */
@Composable
private fun SearchResultsOverlayHost(
    state: () -> SearchUiState,
    isExpanded: Boolean,
    onClose: () -> Unit,
    onResultClick: (SearchHit) -> Unit,
    onTypeFilterToggle: (SearchHitType) -> Unit,
    onClearTypeFilters: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SearchResultsOverlay(
        state = state(),
        isExpanded = isExpanded,
        onClose = onClose,
        onResultClick = onResultClick,
        onTypeFilterToggle = onTypeFilterToggle,
        onClearTypeFilters = onClearTypeFilters,
        onRetry = onRetry,
        modifier = modifier,
    )
}

/**
 * The rail layout's content insets: the system's, plus the floating mini player's footprint, so the end of Home,
 * Library and Discover scrolls clear of the toolbar (the phone layout gets this from its Scaffold's bottomBar).
 */
@Composable
internal fun railContentInsets(): WindowInsets =
    ScaffoldDefaults.contentWindowInsets.union(LocalNowPlayingInsets.current)

/**
 * The phone shell's bottom bar: the mini player stacked above the navigation bar. While the mini player morphs into
 * Now Playing the navigation bar slides away in its layer, so neither this nor the bar recomposes per frame.
 */
@Composable
internal fun ShellBottomBar(
    nowPlayingContent: @Composable () -> Unit,
    navigation: @Composable () -> Unit,
) {
    LocalCompositionProbe.current("ShellBottomBar")
    val standing = LocalStandingOffer.current
    val density = LocalDensity.current
    DisposableEffect(standing) { onDispose { standing?.shellBarsHeight = 0.dp } }
    Column {
        // The standing offer is drawn over the whole app; what the tabs show stays clear of it.
        Spacer(Modifier.height(standingOfferClearance()))
        Column(Modifier.onSizeChanged { standing?.shellBarsHeight = with(density) { it.height.toDp() } }) {
            nowPlayingContent()
            navigation()
        }
    }
}
