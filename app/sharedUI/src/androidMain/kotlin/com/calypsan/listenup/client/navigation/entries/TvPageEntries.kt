package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.features.tv.PersonPhoto
import com.calypsan.listenup.client.features.nowplaying.inBook
import com.calypsan.listenup.client.features.tv.isSortedBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.shell.ShellDestination
import com.calypsan.listenup.client.features.shell.ShellStart
import com.calypsan.listenup.client.features.tv.CouldNotLoad
import com.calypsan.listenup.client.features.tv.TvBookActions
import com.calypsan.listenup.client.features.tv.TvBookScreen
import com.calypsan.listenup.client.features.tv.TvGonePage
import com.calypsan.listenup.client.features.tv.TvLibraryActions
import com.calypsan.listenup.client.features.tv.TvLibraryScreen
import com.calypsan.listenup.client.features.tv.TvLibraryTab
import com.calypsan.listenup.client.features.tv.TvLoadingPage
import com.calypsan.listenup.client.features.tv.TvNowPlaying
import com.calypsan.listenup.client.features.tv.TvPageFrame
import com.calypsan.listenup.client.features.tv.TvPersonPage
import com.calypsan.listenup.client.features.tv.TvSeriesPage
import com.calypsan.listenup.client.features.tv.TvShelfActions
import com.calypsan.listenup.client.features.tv.TvShelfChoice
import com.calypsan.listenup.client.features.tv.TvShelfPage
import com.calypsan.listenup.client.features.tv.TvShelvesPage
import com.calypsan.listenup.client.features.tv.mark
import com.calypsan.listenup.client.features.tv.booksOf
import com.calypsan.listenup.client.features.tv.onTelevision
import com.calypsan.listenup.client.features.tv.tvLibraryContent
import com.calypsan.listenup.client.navigation.ContributorBooks
import com.calypsan.listenup.client.navigation.MyShelves
import com.calypsan.listenup.client.navigation.SeriesDetail
import com.calypsan.listenup.client.navigation.ShelfDetail
import com.calypsan.listenup.client.navigation.TvRoutes
import com.calypsan.listenup.client.navigation.popFrom
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailViewModel
import com.calypsan.listenup.client.presentation.contributordetail.ContributorBooksViewModel
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailViewModel
import com.calypsan.listenup.client.presentation.library.LibraryUiEvent
import com.calypsan.listenup.client.presentation.library.LibraryUiState
import com.calypsan.listenup.client.presentation.library.LibraryViewModel
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailViewModel
import com.calypsan.listenup.client.presentation.shelf.MyShelvesUiState
import com.calypsan.listenup.client.presentation.shelf.MyShelvesViewModel
import com.calypsan.listenup.client.presentation.shelf.ShelfDetailUiState
import com.calypsan.listenup.client.presentation.shelf.ShelfDetailViewModel
import com.calypsan.listenup.core.BookId
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.tv_cause_playback_no_longer_available
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val AUTHOR = "author"
private const val NARRATOR = "narrator"

/**
 * What stands around a page: the book in the player and the way out.
 *
 * @param about The book the page is about, which needs no second way to itself.
 */
@Composable
private fun TvRoutes.frame(
    about: String? = null,
    leave: () -> Unit,
): TvPageFrame {
    val state by player.uiState.collectAsStateWithLifecycle()
    val isPlayerOpen by player.expanded.collectAsStateWithLifecycle()
    val partState by parts.uiState.collectAsStateWithLifecycle()
    val loaded = state as? PlayerUiState.Loaded
    return TvPageFrame(
        playing =
            loaded?.takeIf { it.book.id != about }?.run {
                TvNowPlaying(
                    book.onTelevision(partState.inBook(this).part),
                    isPlaying = phase == PlayerPhase.Playing,
                    open = player::expand,
                )
            },
        isCovered = isPlayerOpen && loaded != null,
        leave = leave,
    )
}

@Composable
internal fun TvRoutes.frame(
    page: NavKey,
    about: String? = null,
): TvPageFrame = frame(about = about, leave = { backStack.popFrom(page) })

/** The Library on a television. */
@Composable
internal fun TvLibraryEntry(
    routes: TvRoutes,
    library: LibraryViewModel = koinViewModel(),
) {
    LaunchedEffect(library) { library.onScreenVisible() }
    val state by library.uiState.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(TvLibraryTab.Books) }
    val content = remember(state, tab) { tvLibraryContent(state, tab) }
    val status = (state as? LibraryUiState.Loaded)?.bookStatus.orEmpty()
    RoomTheme {
        ShellStart()
        TvLibraryScreen(
            tab = tab,
            content = content,
            markOf = { status[BookId(it)]?.mark() },
            actions =
                TvLibraryActions(
                    openTab = { tab = it },
                    openBook = routes::openBook,
                    openSeries = { routes.backStack.add(SeriesDetail(it)) },
                    openPerson = { personId ->
                        val role = if (tab == TvLibraryTab.Narrators) NARRATOR else AUTHOR
                        routes.backStack.add(ContributorBooks(personId, role))
                    },
                    show = { library.onEvent(LibraryUiEvent.StatusFilterChanged(it)) },
                    sortBy = { category ->
                        val isInUse = content.isSortedBy(category)
                        library.onEvent(
                            if (isInUse) {
                                LibraryUiEvent.BooksDirectionToggled
                            } else {
                                LibraryUiEvent.BooksCategoryChanged(category)
                            },
                        )
                    },
                    tryAgain = { library.onEvent(LibraryUiEvent.RefreshRequested) },
                ),
            frame = routes.frame(leave = { routes.shell.onDestinationChange(ShellDestination.Home) }),
        )
    }
}

/** One series on a television. */
@Composable
internal fun TvSeriesEntry(
    routes: TvRoutes,
    page: SeriesDetail,
    series: SeriesDetailViewModel = koinViewModel(),
) {
    LaunchedEffect(page.seriesId) { series.loadSeries(page.seriesId) }
    val state by series.state.collectAsStateWithLifecycle()
    RoomTheme {
        TvSeriesPage(
            state = state,
            frame = routes.frame(page),
            openBook = routes::openBook,
            tryAgain = { series.loadSeries(page.seriesId) },
        )
    }
}

/**
 * An author or a narrator on a television.
 *
 * @param role What they did, or null for whatever they did most.
 */
@Composable
internal fun TvPersonEntry(
    routes: TvRoutes,
    page: NavKey,
    contributorId: String,
    role: String?,
    person: ContributorDetailViewModel = koinViewModel(),
    books: ContributorBooksViewModel = koinViewModel(),
) {
    LaunchedEffect(contributorId) { person.loadContributor(contributorId) }
    val personState by person.state.collectAsStateWithLifecycle()
    val ready = personState as? ContributorDetailUiState.Ready
    val shownRole = role ?: ready?.roleSections?.maxByOrNull { it.bookCount }?.role
    LaunchedEffect(contributorId, shownRole) { if (shownRole != null) books.loadBooks(contributorId, shownRole) }
    val state by books.state.collectAsStateWithLifecycle()
    val frame = routes.frame(page)
    RoomTheme {
        if (personState == ContributorDetailUiState.NotFound) {
            TvGonePage(why = null, frame = frame, openLibrary = routes::openLibrary)
        } else {
            TvPersonPage(
                picture = ready?.run { { PersonPhoto(contributor) } },
                state = booksOf(personState, role, state),
                frame = frame,
                openBook = routes::openBook,
                tryAgain = { person.loadContributor(contributorId) },
            )
        }
    }
}

/** All of somebody's shelves on a television. */
@Composable
internal fun TvShelvesEntry(
    routes: TvRoutes,
    shelves: MyShelvesViewModel = koinViewModel(),
) {
    val state by shelves.state.collectAsStateWithLifecycle()
    val frame = routes.frame(MyShelves)
    RoomTheme {
        when (val shown = state) {
            MyShelvesUiState.Loading -> {
                TvLoadingPage(frame)
            }

            is MyShelvesUiState.Error -> {
                CouldNotLoad(why = shown.error.message, frame = frame, tryAgain = shelves::refresh)
            }

            is MyShelvesUiState.Ready -> {
                TvShelvesPage(
                    shelves = shown.shelves,
                    frame = frame,
                    openShelf = { routes.backStack.add(ShelfDetail(it)) },
                    openLibrary = routes::openLibrary,
                )
            }
        }
    }
}

/** One shelf on a television. */
@Composable
internal fun TvShelfEntry(
    routes: TvRoutes,
    page: ShelfDetail,
    shelf: ShelfDetailViewModel = koinViewModel(),
) {
    LaunchedEffect(page.shelfId) { shelf.loadShelf(page.shelfId) }
    val state by shelf.state.collectAsStateWithLifecycle()
    val frame = routes.frame(page)
    RoomTheme {
        when (val shown = state) {
            ShelfDetailUiState.Idle, ShelfDetailUiState.Loading -> {
                TvLoadingPage(frame)
            }

            is ShelfDetailUiState.Error -> {
                CouldNotLoad(why = shown.message, frame = frame, tryAgain = { shelf.loadShelf(page.shelfId) })
            }

            is ShelfDetailUiState.Ready -> {
                TvShelfPage(
                    shelf = shown.detail,
                    frame = frame,
                    openBook = routes::openBook,
                    openLibrary = routes::openLibrary,
                )
            }
        }
    }
}

/** One book on a television. */
@Composable
internal fun TvBookEntry(
    routes: TvRoutes,
    page: NavKey,
    bookId: String,
    book: BookDetailViewModel = koinViewModel(),
    series: SeriesDetailViewModel = koinViewModel(),
) {
    LaunchedEffect(bookId) { book.loadBook(bookId) }
    val state by book.state.collectAsStateWithLifecycle()
    val frame = routes.frame(page, about = bookId)
    RoomTheme {
        when (val shown = state) {
            BookDetailUiState.Loading -> {
                TvLoadingPage(frame)
            }

            is BookDetailUiState.Error -> {
                TvGonePage(
                    why = stringResource(Res.string.tv_cause_playback_no_longer_available),
                    frame = frame,
                    openLibrary = routes::openLibrary,
                )
            }

            is BookDetailUiState.Ready -> {
                val seriesId = shown.seriesPaths.firstOrNull()?.seriesId
                LaunchedEffect(seriesId) { if (seriesId != null) series.loadSeries(seriesId) }
                TvBookEntry(routes = routes, frame = frame, shown = shown, book = book, series = series)
            }
        }
    }
}

@Composable
private fun TvBookEntry(
    routes: TvRoutes,
    frame: TvPageFrame,
    shown: BookDetailUiState.Ready,
    book: BookDetailViewModel,
    series: SeriesDetailViewModel,
) {
    val seriesState by series.state.collectAsStateWithLifecycle()
    val shelves by book.myShelves.collectAsStateWithLifecycle()
    val holding by book.shelvesContainingBook.collectAsStateWithLifecycle()
    val bookId = shown.book.id.value
    val picked by remember(routes, bookId) { routes.parts.observePicked(BookId(bookId)) }
        .collectAsStateWithLifecycle(initialValue = null)
    TvBookScreen(
        content = remember(shown, seriesState, picked) { shown.onTelevision(seriesState, picked) },
        shelves =
            shelves.map { shelf ->
                TvShelfChoice(
                    id = shelf.id.value,
                    name = shelf.name,
                    bookCount = shelf.bookCount,
                    hasBook = holding.any { it.id == shelf.id },
                )
            },
        actions =
            TvBookActions(
                play = { routes.play(bookId) },
                playFrom = { routes.playFrom(bookId, startMs = it) },
                tryAgain = book::retryConnection,
                openBook = routes::openBook,
                openPerson = { credit ->
                    val role = if (credit.isNarrator) NARRATOR else AUTHOR
                    routes.backStack.add(ContributorBooks(credit.contributorId, role))
                },
                shelves =
                    TvShelfActions(
                        put = book::addBookToShelf,
                        takeOff = book::removeBookFromShelf,
                        hasFailed = shown.shelfError != null,
                        seen = book::clearShelfError,
                    ),
            ),
        frame = frame,
    )
}
