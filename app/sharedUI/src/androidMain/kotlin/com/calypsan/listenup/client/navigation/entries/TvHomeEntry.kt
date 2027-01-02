package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.features.tv.isListening
import com.calypsan.listenup.client.features.tv.TvLostPlacePanel
import com.calypsan.listenup.client.features.tv.rememberTvStoryStarter
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.design.components.UserAvatar
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.nowplaying.inBook
import com.calypsan.listenup.client.features.rest.LocalScreenRest
import com.calypsan.listenup.client.features.rest.RestingCover
import com.calypsan.listenup.client.features.shell.ShellDestination
import com.calypsan.listenup.client.features.shell.ShellStart
import com.calypsan.listenup.client.features.tv.ReelActions
import com.calypsan.listenup.client.features.tv.RowActions
import com.calypsan.listenup.client.features.tv.TvBook
import com.calypsan.listenup.client.features.tv.TvHomeActions
import com.calypsan.listenup.client.features.tv.TvHomeContent
import com.calypsan.listenup.client.features.tv.TvHomeScreen
import com.calypsan.listenup.client.features.tv.TvHomeSources
import com.calypsan.listenup.client.features.tv.TvLoadedBook
import com.calypsan.listenup.client.features.tv.TvPerson
import com.calypsan.listenup.client.features.tv.TvRow
import com.calypsan.listenup.client.features.tv.canHear
import com.calypsan.listenup.client.features.tv.isOver
import com.calypsan.listenup.client.features.tv.onTelevision
import com.calypsan.listenup.client.features.tv.tvHomeContent
import com.calypsan.listenup.client.navigation.MyShelves
import com.calypsan.listenup.client.navigation.Settings
import com.calypsan.listenup.client.navigation.ShelfDetail
import com.calypsan.listenup.client.navigation.TvRoutes
import com.calypsan.listenup.client.navigation.TvSearch
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.discover.DiscoverViewModel
import com.calypsan.listenup.client.presentation.home.HomeViewModel
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.readingorder.PartStarterViewModel
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** A television's Home or Library, whichever they are on. */
@Composable
internal fun TvShellEntry(routes: TvRoutes) {
    // Outside the condition, so that coming back lands on the book they left from.
    val places = rememberSaveableStateHolder()
    val destination = routes.shell.currentDestination()
    places.SaveableStateProvider(destination.route) {
        when (destination) {
            ShellDestination.Library -> {
                TvLibraryEntry(routes)
            }

            // Discover has no page here: what others listen to is on Home.
            ShellDestination.Home, ShellDestination.Discover -> {
                TvHomeEntry(routes)
            }
        }
    }
}

/** The covers that have been on screen while the library arrives. */
private class ShownSoFar {
    var books: List<TvBook> = []
}

/** Home on a television, over the same view models as every other Home. */
@Composable
private fun TvHomeEntry(
    routes: TvRoutes,
    home: HomeViewModel = koinViewModel(),
    discover: DiscoverViewModel = koinViewModel(),
    users: UserRepository = koinInject(),
    partStarter: PartStarterViewModel = koinViewModel(),
) {
    val backStack = routes.backStack
    val player = routes.player
    val homeState by home.state.collectAsStateWithLifecycle()
    val fresh by discover.discoverBooksState.collectAsStateWithLifecycle()
    val recent by discover.recentlyAddedState.collectAsStateWithLifecycle()
    val others by discover.currentlyListeningState.collectAsStateWithLifecycle()
    val playerState by player.uiState.collectAsStateWithLifecycle()
    val isPlayerOpen by player.expanded.collectAsStateWithLifecycle()
    val person = rememberTvPerson(users)
    val partState by routes.parts.uiState.collectAsStateWithLifecycle()
    val book = playerState as? PlayerUiState.Loaded
    val part = book?.let { partState.inBook(it).part }
    val loaded =
        book?.run {
            TvLoadedBook(
                book = this.book.onTelevision(part),
                isPlaying = phase == PlayerPhase.Playing,
                isOver = phase.isOver,
            )
        }
    val isPlaying = loaded?.isPlaying == true
    val profiles = LocalDeviceProfiles.current
    val name = profiles?.run { firstName.ifBlank { null } }
    val profileEntry = profileMenuEntry(backStack, player)
    val activity = LocalActivity.current
    val context = LocalContext.current
    val hasMicrophone = remember(context) { context.canHear() }

    val stories =
        rememberTvStoryStarter(events = partStarter.events, play = partStarter::play, onStarted = player::expand)
    val soFar = remember { ShownSoFar() }
    val content =
        remember(homeState, fresh, recent, others, loaded) {
            tvHomeContent(
                TvHomeSources(
                    home = homeState,
                    fresh = fresh,
                    recent = recent,
                    others = others,
                    loaded = loaded,
                    shownSoFar = soFar.books,
                ),
            ).also { soFar.books = (it as? TvHomeContent.Arriving)?.soFar?.books.orEmpty() }
        }
    val rest = LocalScreenRest.current
    // They stay for the other pages, until the library closes (RestOverPlayingBook).
    LaunchedEffect(rest, content) { content.restingCovers().ifEmpty { null }?.let { rest?.covers = it } }

    RoomTheme {
        ShellStart()
        TvHomeScreen(
            content = content,
            person = person?.let { it.copy(name = name ?: it.name) },
            isPlaying = isPlaying,
            isListening = book?.run { phase.isListening } == true,
            isCovered = (isPlayerOpen && book != null) || stories.question != null,
            hasMicrophone = hasMicrophone,
            actions =
                TvHomeActions(
                    search = { backStack.add(TvSearch()) },
                    library = routes::openLibrary,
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
                            play = routes::play,
                            playWholeBook = routes::playWholeBook,
                            playPart = stories::start,
                            open = routes::openBook,
                        ),
                    rows =
                        RowActions(
                            openBook = routes::openBook,
                            playPart = stories::start,
                            openShelf = { shelfId -> backStack.add(ShelfDetail(shelfId)) },
                            seeAllBooks = routes::openLibrary,
                            seeAllShelves = { backStack.add(MyShelves) },
                            avatar = { userId, name, size -> UserAvatar(userId, size, fallbackName = name) },
                        ),
                ),
        )
        TvLostPlacePanel(stories)
    }
}

/**
 * Whoever is listening. They are read anew with every visit to Home; until then it is who it was on the last one, for a
 * face that comes a moment late has lost the focus it had.
 */
@Composable
internal fun rememberTvPerson(users: UserRepository): TvPerson? {
    var last by rememberSaveable(stateSaver = PersonSaver) { mutableStateOf<TvPerson?>(null) }
    val person by remember(users) { users.observeCurrentUser().map { it?.run { TvPerson(id.value, displayName) } } }
        .collectAsStateWithLifecycle(initialValue = last)
    SideEffect { last = person }
    return person
}

private val PersonSaver =
    listSaver<TvPerson?, String>(
        save = { person -> if (person == null) [] else [person.userId, person.name] },
        restore = { [userId, name] -> TvPerson(userId = userId, name = name) },
    )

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
