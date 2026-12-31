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
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.core.BookId

/** Where a television's pages lead, and what they have in common. */
@Stable
internal class TvRoutes(
    val backStack: NavBackStack<NavKey>,
    val shell: ShellWiring,
    val player: PlayerViewModel,
    val parts: PlayingPartViewModel,
) {
    /**
     * Whether the page that shows needs no bar for the player. Those made for a television lead there themselves, or are
     * left with one press of Back; on those that let somebody in, the bar would only be in the way of the buttons.
     */
    fun showsPlayerItself(): Boolean = backStack.lastOrNull().needsNoPlayerBar()

    fun openLibrary() {
        backStack.popBackTo(Shell)
        shell.onDestinationChange(ShellDestination.Library)
    }

    fun openHome() {
        backStack.popBackTo(Shell)
        shell.onDestinationChange(ShellDestination.Home)
    }

    fun openBook(bookId: String) {
        backStack.add(BookDetail(bookId))
    }

    /**
     * Plays it from where they were and opens the player: partway through a part of it, that goes on. A book that is
     * playing already plays on.
     */
    fun play(bookId: String) {
        val loaded = player.uiState.value as? PlayerUiState.Loaded
        val isPlaying = loaded != null && loaded.book.id == bookId && loaded.phase == PlayerPhase.Playing
        // The player opens on this book, not for a moment on the one before.
        if (isPlaying) player.expand() else parts.play(BookId(bookId), onPicked = player::expand)
    }

    /** Plays it as the whole book, though they were in a part of it, and opens the player. */
    fun playWholeBook(bookId: String) {
        player.playWholeBook(BookId(bookId))
        player.expand()
    }

    /** Plays it from [startMs] and opens the player. */
    fun playFrom(
        bookId: String,
        startMs: Long,
    ) {
        parts.playFrom(BookId(bookId), startMs)
        player.expand()
    }
}

/** See [TvRoutes.showsPlayerItself]. */
internal fun NavKey?.needsNoPlayerBar(): Boolean =
    when (this) {
        Shell, MyShelves, Settings, Licenses -> true

        is TvSearch, is BookDetail, is SeriesDetail, is ContributorDetail, is ContributorBooks, is ShelfDetail,
        is LicenseDetail,
        -> true

        Login, ForgotPassword, LibrarySetup -> true

        else -> false
    }

/** Set for the whole library; read it with [tvRoutes]. */
internal val LocalTvRoutes = staticCompositionLocalOf<TvRoutes?> { null }

/** The routes of a television, or null on everything else, which has layouts of its own. */
@Composable
internal fun tvRoutes(): TvRoutes? = LocalTvRoutes.current?.takeIf { LocalDeviceContext.current.isLeanback }
