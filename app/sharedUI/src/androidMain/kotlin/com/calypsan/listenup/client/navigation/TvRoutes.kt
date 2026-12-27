package com.calypsan.listenup.client.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.features.shell.ShellDestination
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.core.BookId

/**
 * Where a television's pages lead, and what they have in common.
 *
 * @param search Knows whether search was asked for, which lies over the shell every other device has.
 */
@Stable
internal class TvRoutes(
    val backStack: NavBackStack<NavKey>,
    val shell: ShellWiring,
    val player: PlayerViewModel,
    private val search: ShellSearchRequests,
) {
    /** Whether search is what the shell shows. */
    val isSearching: Boolean get() = search.isWanted

    /** Whether the page that shows leads to the player itself, and so needs no bar for it. */
    fun showsPlayerItself(): Boolean =
        when (backStack.lastOrNull()) {
            Shell -> !isSearching
            is BookDetail, is SeriesDetail, is ContributorDetail, is ContributorBooks, MyShelves, is ShelfDetail -> true
            else -> false
        }

    fun openLibrary() {
        search.closed()
        backStack.popBackTo(Shell)
        shell.onDestinationChange(ShellDestination.Library)
    }

    fun openHome() {
        search.closed()
        backStack.popBackTo(Shell)
        shell.onDestinationChange(ShellDestination.Home)
    }

    fun openBook(bookId: String) {
        backStack.add(BookDetail(bookId))
    }

    /** Plays it from where they were and opens the player. A book that is playing already plays on. */
    fun play(bookId: String) {
        val loaded = player.uiState.value as? PlayerUiState.Loaded
        val isPlaying = loaded != null && loaded.book.id == bookId && loaded.phase == PlayerPhase.Playing
        if (!isPlaying) player.playBook(BookId(bookId))
        player.expand()
    }

    /** Plays it from [startMs] and opens the player. */
    fun playFrom(
        bookId: String,
        startMs: Long,
    ) {
        player.playBook(BookId(bookId), startAtMs = startMs)
        player.expand()
    }
}

/** Set for the whole library; read it with [tvRoutes]. */
internal val LocalTvRoutes = staticCompositionLocalOf<TvRoutes?> { null }

/** The routes of a television, or null on everything else, which has layouts of its own. */
@Composable
internal fun tvRoutes(): TvRoutes? = LocalTvRoutes.current?.takeIf { LocalDeviceContext.current.isLeanback }
