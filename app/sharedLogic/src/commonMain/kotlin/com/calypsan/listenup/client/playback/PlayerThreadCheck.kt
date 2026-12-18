package com.calypsan.listenup.client.playback

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/**
 * Tells [PlayerSession] whether the caller is already on its scope's thread. Production carries none: the session
 * asks the scope's dispatcher (`Main.immediate` needs no dispatch on the main thread). A spec's scheduler always
 * dispatches, so a spec puts one on the session's scope to say its body is the player's thread.
 */
internal class PlayerThreadCheck(
    val isCurrent: () -> Boolean,
) : AbstractCoroutineContextElement(Key) {
    /** The context key. */
    companion object Key : CoroutineContext.Key<PlayerThreadCheck>
}

/**
 * Whether the caller is already on this player scope's thread: a [PlayerThreadCheck] on the scope decides, else the
 * scope's dispatcher (one that needs no dispatch from here is here).
 */
internal fun CoroutineScope.isOnPlayerThread(): Boolean {
    val context = coroutineContext
    context[PlayerThreadCheck]?.let { return it.isCurrent() }
    val dispatcher = context[ContinuationInterceptor] as? CoroutineDispatcher ?: return true
    return !dispatcher.isDispatchNeeded(context)
}
