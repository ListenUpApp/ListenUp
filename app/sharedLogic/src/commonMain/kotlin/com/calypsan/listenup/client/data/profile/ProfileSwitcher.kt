package com.calypsan.listenup.client.data.profile

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val logger = KotlinLogging.logger {}

/** What a platform does around a switch, so nothing on it still holds the previous person's objects. */
internal interface ProfileUi {
    /** Puts away every screen and the player, and returns once they are gone. */
    suspend fun leave()

    /** Shows the app again, reading everything afresh. */
    suspend fun enter()
}

/** Opens and closes the whole object graph of a profile. At most one is open. */
internal interface ProfileGraphs {
    /** Opens [home], its database included, so a broken one fails here and not on a screen. */
    suspend fun open(home: ProfileHome)

    /** Closes the open graph, however far it got. */
    suspend fun close()
}

/**
 * Moves this process from one person's profile to another's. It lives outside Koin, because it closes Koin.
 *
 * [scope] belongs to the process: a switch closes the screen that asked for it, and must not end with it. If the new
 * profile can't be opened the previous one comes back. If that can't be opened either there is nothing left to show,
 * so the failure is left uncaught: the app stops, and its next start opens the profile the registry still names.
 */
internal class ProfileSwitcher(
    private val registry: ProfileRegistry,
    private val graphs: ProfileGraphs,
    private val ui: ProfileUi,
    private val scope: CoroutineScope,
) {
    /** True while no profile is open. */
    val switching: StateFlow<Boolean>
        field = MutableStateFlow(false)

    private val oneAtATime = Mutex()

    /** Opens [target]. False when it couldn't be opened and the previous profile is back. */
    suspend fun switchTo(target: ProfileHome): Boolean {
        val opened = CompletableDeferred<Boolean>()
        scope.launch { opened.complete(oneAtATime.withLock { move(target) }) }
        return opened.await()
    }

    private suspend fun move(target: ProfileHome): Boolean {
        val previous = registry.open()
        if (previous == target) return true
        switching.value = true
        ui.leave()
        graphs.close()
        val opened = tryOpen(target)
        if (!opened) graphs.open(previous)
        switching.value = false
        ui.enter()
        return opened
    }

    /** Opens [target] and records it, or leaves nothing open. */
    @Suppress("SuspendFunSwallowedCancellation") // ensureActive passes on this switch's own; see below
    private suspend fun tryOpen(target: ProfileHome): Boolean =
        try {
            graphs.open(target)
            registry.markOpen(target)
            true
        } catch (e: Exception) {
            // A timeout inside the new graph is a cancellation too; only this switch's own ending is passed on.
            currentCoroutineContext().ensureActive()
            logger.error(e) { "Could not open the other profile; going back" }
            graphs.close()
            false
        }
}
