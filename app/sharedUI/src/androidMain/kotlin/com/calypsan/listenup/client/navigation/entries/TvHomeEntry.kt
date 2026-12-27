package com.calypsan.listenup.client.navigation.entries

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.design.components.UserAvatar
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.features.rest.LocalScreenRest
import com.calypsan.listenup.client.features.rest.RestingCover
import com.calypsan.listenup.client.features.shell.ShellDestination
import com.calypsan.listenup.client.features.shell.ShellStart
import com.calypsan.listenup.client.features.tv.ReelActions
import com.calypsan.listenup.client.features.tv.RowActions
import com.calypsan.listenup.client.features.tv.TvHomeActions
import com.calypsan.listenup.client.features.tv.TvHomeContent
import com.calypsan.listenup.client.features.tv.TvHomeScreen
import com.calypsan.listenup.client.features.tv.TvHomeSources
import com.calypsan.listenup.client.features.tv.TvLoadedBook
import com.calypsan.listenup.client.features.tv.TvPerson
import com.calypsan.listenup.client.features.tv.TvRow
import com.calypsan.listenup.client.features.tv.holds
import com.calypsan.listenup.client.features.tv.onTelevision
import com.calypsan.listenup.client.features.tv.tvHomeContent
import com.calypsan.listenup.client.navigation.BookDetail
import com.calypsan.listenup.client.navigation.MyShelves
import com.calypsan.listenup.client.navigation.Settings
import com.calypsan.listenup.client.navigation.ShelfDetail
import com.calypsan.listenup.client.navigation.ShellWiring
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.discover.DiscoverViewModel
import com.calypsan.listenup.client.presentation.home.HomeViewModel
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.core.BookId
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Shows a television's Home and returns true while Home is where the [shell] stands. Otherwise Back leads there from
 * the page that is shown instead.
 */
@Composable
internal fun showsTvHome(
    backStack: NavBackStack<NavKey>,
    shell: ShellWiring,
    player: PlayerViewModel,
): Boolean {
    // Outside the condition, so that coming back lands on the book they left from.
    val places = rememberSaveableStateHolder()
    if (shell.currentDestination() != ShellDestination.Home) {
        PlatformBackHandler(enabled = true) { shell.onDestinationChange(ShellDestination.Home) }
        return false
    }
    places.SaveableStateProvider(ShellDestination.Home.route) {
        TvHomeEntry(
            backStack = backStack,
            player = player,
            openLibrary = { shell.onDestinationChange(ShellDestination.Library) },
            openSearch = {
                // Search lies over the Library here, which Back then leads out of.
                shell.onDestinationChange(ShellDestination.Library)
                shell.onOpenSearch()
            },
        )
    }
    return true
}

/** Home on a television, over the same view models as every other Home. */
@Composable
private fun TvHomeEntry(
    backStack: NavBackStack<NavKey>,
    player: PlayerViewModel,
    openLibrary: () -> Unit,
    openSearch: () -> Unit,
    home: HomeViewModel = koinViewModel(),
    discover: DiscoverViewModel = koinViewModel(),
    users: UserRepository = koinInject(),
) {
    val homeState by home.state.collectAsStateWithLifecycle()
    val fresh by discover.discoverBooksState.collectAsStateWithLifecycle()
    val recent by discover.recentlyAddedState.collectAsStateWithLifecycle()
    val others by discover.currentlyListeningState.collectAsStateWithLifecycle()
    val playerState by player.uiState.collectAsStateWithLifecycle()
    val isPlayerOpen by player.expanded.collectAsStateWithLifecycle()
    val user by remember(users) { users.observeCurrentUser() }.collectAsStateWithLifecycle(initialValue = null)
    val book = playerState as? PlayerUiState.Loaded
    val loaded = book?.let { TvLoadedBook(it.book.onTelevision(), isPlaying = it.phase == PlayerPhase.Playing) }
    val isPlaying = loaded?.isPlaying == true
    val profiles = LocalDeviceProfiles.current
    val name = profiles?.run { firstName.ifBlank { null } }
    val profileEntry = profileMenuEntry(backStack, player)
    val activity = LocalActivity.current

    val content =
        remember(homeState, fresh, recent, others, loaded) {
            tvHomeContent(
                TvHomeSources(
                    home = homeState,
                    fresh = fresh,
                    recent = recent,
                    others = others,
                    loaded = loaded,
                ),
            )
        }
    val rest = LocalScreenRest.current
    // They stay for the other pages, until the library closes (RestOverPlayingBook).
    LaunchedEffect(rest, content) { content.restingCovers().ifEmpty { null }?.let { rest?.covers = it } }

    RoomTheme {
        ShellStart()
        TvHomeScreen(
            content = content,
            person =
                user?.let {
                    TvPerson(it.id.value, name ?: it.displayName)
                },
            isPlaying = isPlaying,
            isCovered = isPlayerOpen && book != null,
            actions =
                TvHomeActions(
                    search = openSearch,
                    library = openLibrary,
                    settings = { backStack.add(Settings) },
                    tryAgain = {
                        home.retryConnection()
                        home.refresh()
                        discover.retryListeningNow()
                        discover.retryRecentlyAdded()
                    },
                    switchProfile = profileEntry?.let { profiles?.switchProfile },
                    leave = {
                        // A playing book plays on behind whatever they go to. Otherwise the next person may choose.
                        if (isPlaying || profiles == null) activity?.moveTaskToBack(true) else profiles.switchProfile()
                    },
                    reel =
                        ReelActions(
                            play = { bookId ->
                                if (!loaded.holds(bookId) || !isPlaying) player.playBook(BookId(bookId))
                                player.expand()
                            },
                            open = { bookId -> backStack.add(BookDetail(bookId)) },
                        ),
                    rows =
                        RowActions(
                            openBook = { bookId -> backStack.add(BookDetail(bookId)) },
                            openShelf = { shelfId -> backStack.add(ShelfDetail(shelfId)) },
                            seeAllBooks = openLibrary,
                            seeAllShelves = { backStack.add(MyShelves) },
                            avatar = { userId, name, size -> UserAvatar(userId, size, fallbackName = name) },
                        ),
                ),
        )
    }
}

/** The covers on Home, for the screen to show while it rests. */
private fun TvHomeContent.restingCovers(): List<RestingCover> {
    val books = this as? TvHomeContent.Books ?: return []
    val rows = books.rows.filterIsInstance<TvRow.Books>().flatMap { it.books }
    return (
        books.reel
            ?.books
            .orEmpty()
            .map { it.book } + rows
    ).distinctBy { it.id }
        .map { RestingCover(bookId = it.id, title = it.title, coverPath = it.coverPath, coverHash = it.coverHash) }
}
