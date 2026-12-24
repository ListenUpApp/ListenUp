package com.calypsan.listenup.web.design

import com.calypsan.listenup.web.ViewportFrame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.w3c.dom.MutationObserver
import org.w3c.dom.MutationObserverInit

/** Waits for [condition], for as long as a landing takes and a little over. */
internal suspend fun awaitThat(
    what: String,
    condition: () -> Boolean,
) {
    try {
        withTimeout(WAIT_MS) { while (!condition()) delay(16) }
    } catch (timeout: TimeoutCancellationException) {
        throw AssertionError("timed out waiting for: $what", timeout)
    }
}

/** What the lit row on this page is, by its anchor; null while none is. */
internal fun ViewportFrame.litRow(): String? =
    host.ownerDocument!!.querySelector(".land.is-lit")?.getAttribute(LANDING_ANCHOR)

/**
 * Waits for the row at [anchor] to light. The page tells of it as it happens: a row is lit for a moment only, and a
 * page too busy to be asked in that moment would seem never to have lit it.
 */
internal suspend fun ViewportFrame.awaitLit(anchor: String) {
    val lit = CompletableDeferred<Unit>()
    val observer = MutationObserver { _, _ -> if (litRow() == anchor) lit.complete(Unit) }
    observer.observe(
        host.ownerDocument!!,
        MutationObserverInit(subtree = true, childList = true, attributes = true),
    )
    try {
        if (litRow() == anchor) return
        withTimeout(WAIT_MS) { lit.await() }
    } catch (timeout: TimeoutCancellationException) {
        throw AssertionError("$anchor never lit", timeout)
    } finally {
        observer.disconnect()
    }
}

private const val WAIT_MS = 4_000L
