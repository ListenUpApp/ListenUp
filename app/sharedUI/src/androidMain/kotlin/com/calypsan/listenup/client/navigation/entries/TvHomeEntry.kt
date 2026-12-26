package com.calypsan.listenup.client.navigation.entries

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.design.components.UserAvatar
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.features.shell.ShellStart
import com.calypsan.listenup.client.features.tv.ReelActions
import com.calypsan.listenup.client.features.tv.RowActions
import com.calypsan.listenup.client.features.tv.TvHomeActions
import com.calypsan.listenup.client.features.tv.TvHomeScreen
import com.calypsan.listenup.client.features.tv.TvHomeSources
import com.calypsan.listenup.client.features.tv.TvLoadedBook
import com.calypsan.listenup.client.features.tv.TvPerson
import com.calypsan.listenup.client.features.tv.tvHomeContent
import com.calypsan.listenup.client.navigation.BookDetail
import com.calypsan.listenup.client.navigation.MyShelves
import com.calypsan.listenup.client.navigation.Settings
import com.calypsan.listenup.client.navigation.ShelfDetail
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.discover.DiscoverViewModel
import com.calypsan.listenup.client.presentation.home.HomeViewModel
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.core.BookId
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** Home on a television, over the same view models as every other Home. */
@Composable
internal fun TvHomeEntry(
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
    val loaded = book?.let { TvLoadedBook(it.book.id, isPlaying = it.phase == PlayerPhase.Playing) }
    val isPlaying = loaded?.isPlaying == true
    val profiles = LocalDeviceProfiles.current
    val profileEntry = profileMenuEntry(backStack, player)
    val activity = LocalActivity.current

    RoomTheme {
        ShellStart()
        TvHomeScreen(
            content =
                remember(homeState, fresh, recent, others, loaded) {
                    tvHomeContent(TvHomeSources(homeState, fresh, recent, others, loaded))
                },
            person = user?.let { TvPerson(it.id.value, profiles?.firstName?.ifBlank { null } ?: it.displayName) },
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
                    switchProfile = if (profileEntry == null) null else profiles?.switchProfile,
                    leave = {
                        // A playing book plays on behind whatever they go to. Otherwise the next person may choose.
                        if (isPlaying || profiles == null) activity?.moveTaskToBack(true) else profiles.switchProfile()
                    },
                    reel =
                        ReelActions(
                            play = { bookId ->
                                if (bookId != loaded?.id || !isPlaying) player.playBook(BookId(bookId))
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
