package com.calypsan.listenup.client.navigation

import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.features.nowplaying.PlayerNavigation

/**
 * The player's navigation on this back stack: one set of destinations for the mini-player and Now Playing
 * (`NowPlayingHost`) and for the PDF reader's own player, so a player event lands in the same place from either.
 * Sign in and the inbox are the routes the lapsed-session banner and the admin Inbox entry use.
 */
internal fun MutableList<NavKey>.playerNavigation(isLeanback: Boolean): PlayerNavigation =
    PlayerNavigation(
        onNavigateToBook = { bookId -> add(BookDetail(bookId)) },
        onNavigateToDocument = { path, title, fromNowPlaying -> add(DocumentViewer(path, title, fromNowPlaying)) },
        onOpenSignIn = { openSignIn(isLeanback) },
        onOpenInbox = { add(AdminInbox) },
    )

/** Whether this is where signing in begins: a code for a phone on a television, and the form everywhere else. */
internal val NavKey?.isSignIn: Boolean get() = this == Login || this == DeviceCode

/** Opens signing in again over the library, unless it is open already. */
internal fun MutableList<NavKey>.openSignIn(isLeanback: Boolean) {
    if (!lastOrNull().isSignIn) add(if (isLeanback) DeviceCode else Login)
}

/** Closes signing in again, and the form with it that a television opens over its code. */
internal fun MutableList<NavKey>.closeSignIn() {
    if (!lastOrNull().isSignIn) return
    popFrom(Login)
    popFrom(DeviceCode)
}
