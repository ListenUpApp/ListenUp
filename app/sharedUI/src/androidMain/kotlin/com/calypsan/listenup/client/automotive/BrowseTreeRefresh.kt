package com.calypsan.listenup.client.automotive

import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.RecentBooks
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * Has the cars browsing this session ask for its tree again whenever the sign-in wall goes up or comes down in
 * [states] (#1245), until the caller's scope is cancelled.
 *
 * A head unit caches what it was last handed and has no reason of its own to ask again: signing in on the phone left
 * the car showing a sign-in wall over a readable library, signing out left it showing a library the listener had left,
 * and a tree served while the sign-in was still undecided stayed as it was once the sign-in turned out to be signed
 * out. `notifyChildrenChanged` is the signal that closes that loop, and every statically-known node gets it:
 * refreshing only the root would leave a unit parked on By Series still staring at the stale answer.
 *
 * It reaches only the nodes a car is subscribed to, so the session's callback must accept a subscription whatever the
 * sign-in says. The change itself comes from [browseWallChanges], derived from the same predicate the browse callbacks
 * gate on, so the refresh cannot disagree with the wall it puts up or clears.
 */
internal suspend fun MediaLibrarySession.refreshAtWallChanges(states: Flow<AuthState>) {
    states.browseWallChanges().collect {
        logger.info { "Sign-in wall changed — refreshing the Auto browse tree" }
        refreshEveryNode()
    }
}

/**
 * Has the cars browsing this session ask for its tree again once the library has arrived: each time [firstSyncRunning]
 * ends, until the caller's scope is cancelled.
 *
 * The refresh at sign-in comes before any book has, so a car parked on By Author was left with an empty list for the
 * whole drive. One refresh at the end, rather than one for every book that lands.
 */
internal suspend fun MediaLibrarySession.refreshAfterFirstSync(firstSyncRunning: Flow<Boolean>) {
    // The first value is how things stand, not an end.
    firstSyncRunning.distinctUntilChanged().drop(1).filterNot { it }.collect {
        logger.info { "First sync ended — refreshing the Auto browse tree" }
        refreshEveryNode()
    }
}

/**
 * Has the cars that have Continue Listening open ask for it again each time [recentBooks] lists or names its books
 * differently: the next story of a book starts with the car parked on the list. Follows them only while a car has it
 * open. Main thread.
 */
internal class OpenContinueListening(
    private val recentBooks: RecentBooks,
    private val scope: CoroutineScope,
) {
    private var following: Job? = null

    /** A car of [session] opened the list. */
    fun opened(session: MediaLibrarySession) {
        if (following?.isActive == true) return
        following =
            scope.launch {
                // The first value is how things stand, not a change.
                recentBooks.observe(CONTINUE_LISTENING_LIMIT).drop(1).collect {
                    session.refreshNode(BrowseTree.CONTINUE_LISTENING)
                }
            }
    }

    /** [browser] closed the list, or went away. Another car of [session] may still have it open. */
    fun closed(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
    ) {
        if (session.getSubscribedControllers(BrowseTree.CONTINUE_LISTENING).all { it == browser }) allClosed()
    }

    /** No car is here any more. */
    fun allClosed() {
        following?.cancel()
        following = null
    }
}

/** Has every car browsing this session ask for its tree again. */
internal fun MediaLibrarySession.refreshEveryNode() = BrowseTree.BROWSABLE_NODES.forEach { node -> refreshNode(node) }

/** Has every car subscribed to [node] ask for its children again. */
internal fun MediaLibrarySession.refreshNode(node: String) {
    // Int.MAX_VALUE is Media3's documented "child count unknown": the head unit asks onGetChildren for the real list.
    notifyChildrenChanged(node, Int.MAX_VALUE, null)
}
