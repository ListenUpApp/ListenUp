package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.navigation.PinSetup
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.design.components.ProfileMenuEntry
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.presentation.profiles.PinOffer
import com.calypsan.listenup.client.presentation.profiles.PinSetupViewModel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.features.bookdetail.BookDetailPlatformActions
import com.calypsan.listenup.client.navigation.BookEdit
import com.calypsan.listenup.client.share.bookShareUrl
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import com.calypsan.listenup.client.features.bulkedit.PendingSelectionExit
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.design.transitions.HeroEntry
import com.calypsan.listenup.client.domain.model.FacetKind
import androidx.compose.foundation.layout.PaddingValues
import com.calypsan.listenup.client.features.discover.DiscoverScreen
import com.calypsan.listenup.client.features.library.LibraryScreen
import com.calypsan.listenup.client.features.shell.components.AppHeaderSlot
import com.calypsan.listenup.client.presentation.books.BookMultiSelectViewModel
import com.calypsan.listenup.client.features.nowplaying.NowPlayingBar
import com.calypsan.listenup.client.features.setup.scan.LibraryScanScreen
import com.calypsan.listenup.client.features.shell.AppShell
import com.calypsan.listenup.client.features.shell.ShellDestination
import com.calypsan.listenup.client.navigation.Admin
import com.calypsan.listenup.client.navigation.AdminInbox
import com.calypsan.listenup.client.navigation.BookDetail
import com.calypsan.listenup.client.navigation.BookDetailFocus
import com.calypsan.listenup.client.navigation.BrowseFacet
import com.calypsan.listenup.client.navigation.BulkEdit
import com.calypsan.listenup.client.navigation.CreateInvite
import com.calypsan.listenup.client.navigation.DiscoverActivity
import com.calypsan.listenup.client.navigation.CreateShelf
import com.calypsan.listenup.client.navigation.ListeningHistory
import com.calypsan.listenup.client.navigation.MyShelves
import com.calypsan.listenup.client.navigation.ContributorDetail
import com.calypsan.listenup.client.navigation.Notifications
import com.calypsan.listenup.client.navigation.SeriesDetail
import com.calypsan.listenup.client.navigation.Settings
import com.calypsan.listenup.client.navigation.LocalShellSearchRequests
import com.calypsan.listenup.client.navigation.Shell
import com.calypsan.listenup.client.navigation.ShelfDetail
import com.calypsan.listenup.client.navigation.UserProfile
import com.calypsan.listenup.client.presentation.library.LibraryViewModel
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.client.presentation.startup.LibraryReadiness
import com.calypsan.listenup.core.BookId
import org.koin.compose.viewmodel.koinViewModel
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.features.share.shareBookLink
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_share_unavailable
import org.jetbrains.compose.resources.getString

/** Shell (root) navigation entry — the main app scaffold with bottom nav. */
internal fun EntryProviderScope<NavKey>.shellEntry(
    backStack: NavBackStack<NavKey>,
    currentShellDestination: () -> ShellDestination,
    onDestinationChange: (ShellDestination) -> Unit,
    nowPlayingViewModel: PlayerViewModel,
    readiness: () -> LibraryReadiness,
    onSignOut: () -> Unit,
    onContinueToPartialLibrary: () -> Unit,
    pendingSelectionExit: PendingSelectionExit,
    onOpenSearch: () -> Unit,
) {
    entry<Shell> {
        val isTelevision = LocalDeviceContext.current.isLeanback
        val homePlaces = rememberSaveableStateHolder()
        if (isTelevision && currentShellDestination() == ShellDestination.Home) {
            homePlaces.SaveableStateProvider(ShellDestination.Home.route) {
                TvHomeEntry(
                    backStack = backStack,
                    player = nowPlayingViewModel,
                    openLibrary = { onDestinationChange(ShellDestination.Library) },
                    openSearch = {
                        // Search lies over the Library here, which Back then leads out of.
                        onDestinationChange(ShellDestination.Library)
                        onOpenSearch()
                    },
                )
            }
            return@entry
        }
        PlatformBackHandler(enabled = isTelevision) { onDestinationChange(ShellDestination.Home) }

        // Read the hoisted state INSIDE the entry content (not as a captured parameter) so the
        // shell recomposes when the selected tab or readiness changes. NavDisplay does not
        // re-invoke this entry builder when only those values change (the Shell back-stack key is
        // unchanged), so a captured snapshot would go stale — bottom-nav taps would no-op.
        val readinessState = readiness()

        // Readiness gate: while the initial library population is running we show a
        // dedicated full-screen progress screen and DO NOT mount the shell — so the
        // user never navigates an empty app, and the Library grid + Coil don't decode
        // a thousand covers while the sync/catch-up is still churning (which exhausted
        // the heap → OOM). Populating spans the server scan AND the client import, so
        // when it clears the books are already in Room (see applyScanEvent).
        (readinessState as? LibraryReadiness.Populating)?.let { populating ->
            LibraryScanScreen(
                scanProgress = populating.progress,
                stalled = populating.stalled,
                onContinue = onContinueToPartialLibrary,
            )
            return@entry
        }

        // Preload library data by injecting LibraryViewModel early
        @Suppress("UNUSED_VARIABLE")
        val libraryViewModel: LibraryViewModel = koinViewModel()

        val selectionModels = rememberTabSelectionModels()
        val leaveTab = selectionModels.endingSelectionOnLeave(currentShellDestination, onDestinationChange)

        // Get search state for overlay
        HeroEntry {
            AppShell(
                currentDestination = currentShellDestination(),
                onDestinationChange = leaveTab,
                searchRequests = LocalShellSearchRequests.current,
                nowPlayingContent = {
                    val playerState by nowPlayingViewModel.uiState.collectAsStateWithLifecycle()
                    val playerExpanded by nowPlayingViewModel.expanded.collectAsStateWithLifecycle()
                    // Deferred read: the 4 Hz position tick recomposes only the scrubber leaf inside
                    // NowPlayingBar, not this shell content or the bar chrome.
                    val nowPlayingProgressState =
                        nowPlayingViewModel
                            .progress
                            .collectAsStateWithLifecycle()
                    NowPlayingBar(
                        state = playerState,
                        progress = { nowPlayingProgressState.value },
                        isExpanded = playerExpanded,
                        onTap = nowPlayingViewModel::expand,
                        onPrimary = nowPlayingViewModel::onPrimary,
                        onSkipBack = { nowPlayingViewModel.skipBack() },
                        onKeepListening = nowPlayingViewModel::cancelSleepTimer,
                        skipBackwardSec = (playerState as? PlayerUiState.Loaded)?.run { settings.skipBackSec } ?: 0,
                    )
                },
                onBookClick = { bookId ->
                    backStack.add(BookDetail(bookId))
                },
                onSeriesClick = { seriesId ->
                    backStack.add(SeriesDetail(seriesId))
                },
                onContributorClick = { contributorId ->
                    backStack.add(ContributorDetail(contributorId))
                },
                onTagClick = { tagId, tagName ->
                    backStack.add(BrowseFacet(kind = FacetKind.Tag, facetId = tagId, facetName = tagName))
                },
                onAdminClick =
                    if (!isTelevision) {
                        { backStack.add(Admin()) }
                    } else {
                        null
                    },
                onSettingsClick = {
                    backStack.add(Settings)
                },
                onNotificationsClick = {
                    backStack.add(Notifications)
                },
                onSignOut = onSignOut,
                profileEntry = profileMenuEntry(backStack, nowPlayingViewModel),
                onUserProfileClick = { userId ->
                    backStack.add(UserProfile(userId))
                },
                homeContent = { padding, appHeader, onNavigateToLibrary, onNavigateToDiscover ->
                    com.calypsan.listenup.client.features.home.HomeScreen(
                        appHeader = appHeader,
                        onBookClick = { bookId -> backStack.add(BookDetail(bookId)) },
                        // P-R5: the same play entry Book Detail and the mini player use (C18).
                        onPlayBook = { bookId -> nowPlayingViewModel.playBook(BookId(bookId)) },
                        onNavigateToLibrary = onNavigateToLibrary,
                        onNavigateToDiscover = onNavigateToDiscover,
                        onShelfClick = { shelfId -> backStack.add(ShelfDetail(shelfId)) },
                        onCreateShelf = { backStack.add(CreateShelf) },
                        onOpenReaders = { bookId -> backStack.add(BookDetail(bookId, BookDetailFocus.Readers)) },
                        onOpenHistory = { date -> backStack.add(ListeningHistory(openAt = date)) },
                        onSeeAllShelves = { backStack.add(MyShelves) },
                        onEditSelected = { bookIds, endSelection ->
                            pendingSelectionExit.arm(endSelection)
                            backStack.add(BulkEdit(bookIds))
                        },
                        multiSelect = selectionModels.home,
                        contentPadding = padding,
                    )
                },
                libraryContent = { padding, appHeader ->
                    LibraryScreen(
                        onBookClick = { bookId -> backStack.add(BookDetail(bookId)) },
                        onSeriesClick = { seriesId -> backStack.add(SeriesDetail(seriesId)) },
                        onAuthorClick = { authorId -> backStack.add(ContributorDetail(authorId)) },
                        onNarratorClick = { narratorId -> backStack.add(ContributorDetail(narratorId)) },
                        appHeader = appHeader,
                        multiSelect = selectionModels.library,
                        onEditSelected = { bookIds, endSelection ->
                            pendingSelectionExit.arm(endSelection)
                            backStack.add(BulkEdit(bookIds))
                        },
                        onPlayBook = { bookId -> nowPlayingViewModel.playBook(BookId(bookId)) },
                        onShareBook = rememberBookSharer(),
                        onEditBook = { bookId -> backStack.add(BookEdit(bookId)) },
                        // Onto the Library's own stack: Back pops to the shell with Library still selected.
                        onOpenInbox = { backStack.add(AdminInbox) },
                        modifier = Modifier.padding(padding),
                    )
                },
                discoverContent = { padding, appHeader ->
                    DiscoverTab(
                        backStack = backStack,
                        appHeader = appHeader,
                        contentPadding = padding,
                        multiSelect = selectionModels.discover,
                        pendingSelectionExit = pendingSelectionExit,
                        onBrowseLibrary = { leaveTab(ShellDestination.Library) },
                    )
                },
            )
        }
    }
}

/** The Discover tab, wired to the shell's navigation and to its own selection model. */
@Composable
private fun DiscoverTab(
    backStack: NavBackStack<NavKey>,
    appHeader: AppHeaderSlot,
    contentPadding: PaddingValues,
    multiSelect: BookMultiSelectViewModel,
    pendingSelectionExit: PendingSelectionExit,
    onBrowseLibrary: () -> Unit,
) {
    DiscoverScreen(
        appHeader = appHeader,
        onShelfClick = { shelfId -> backStack.add(ShelfDetail(shelfId)) },
        onBookClick = { bookId -> backStack.add(BookDetail(bookId)) },
        onUserProfileClick = { userId -> backStack.add(UserProfile(userId)) },
        multiSelect = multiSelect,
        onEditSelected = { bookIds, endSelection ->
            pendingSelectionExit.arm(endSelection)
            backStack.add(BulkEdit(bookIds))
        },
        // Shown only to an admin (DiscoverViewer.canInvite); the route is admin-gated too.
        onInvite = { backStack.add(CreateInvite) },
        onBrowseLibrary = onBrowseLibrary,
        onOpenAllActivity = { backStack.add(DiscoverActivity) },
        contentPadding = contentPadding,
    )
}

/**
 * Shares a book from the Library's menu: the link from the one share builder, Book Detail's sentence, the platform's
 * own sheet. A server that cannot name itself shares no link that resolves nowhere — it says so instead.
 */
@Composable
private fun rememberBookSharer(): (bookId: String, title: String) -> Unit {
    val scope = rememberCoroutineScope()
    val instanceRepository: InstanceRepository = koinInject()
    val shareActions: BookDetailPlatformActions = koinInject()
    val snackbarHostState = LocalSnackbarHostState.current
    return { bookId, title ->
        scope.launch {
            shareBookLink(
                url = bookShareUrl(instanceRepository, BookId(bookId)),
                title = title,
                share = shareActions::shareText,
                onNoLink = { snackbarHostState.showSnackbar(getString(Res.string.book_detail_share_unavailable)) },
            )
        }
    }
}

/** The avatar menu's row about the people here, or null on a server without PINs, where nobody can share a device. */
@Composable
internal fun profileMenuEntry(
    backStack: NavBackStack<NavKey>,
    player: PlayerViewModel,
): ProfileMenuEntry? {
    val offer by koinViewModel<PinSetupViewModel>().offer.collectAsStateWithLifecycle()
    val playing by player.uiState.collectAsStateWithLifecycle()
    val profiles = LocalDeviceProfiles.current
    // People already sharing can always switch, even if the server has gone back to an older version.
    if (profiles == null || (offer == PinOffer.None && !profiles.isShared)) return null
    return ProfileMenuEntry(
        isShared = profiles.isShared,
        isPlaying = (playing as? PlayerUiState.Loaded)?.phase == PlayerPhase.Playing,
        onClick = { if (profiles.isShared) profiles.switchProfile() else backStack.add(PinSetup(toAddSomeone = true)) },
    )
}
