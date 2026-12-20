package com.calypsan.listenup.client.automotive

import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.calypsan.listenup.client.domain.model.AuthState
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.Flow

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
        BrowseTree.BROWSABLE_NODES.forEach { node -> refreshNode(node) }
    }
}

/** Has every car subscribed to [node] ask for its children again. */
internal fun MediaLibrarySession.refreshNode(node: String) {
    // Int.MAX_VALUE is Media3's documented "child count unknown": the head unit asks onGetChildren for the real list.
    notifyChildrenChanged(node, Int.MAX_VALUE, null)
}
