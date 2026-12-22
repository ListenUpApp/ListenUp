package com.calypsan.listenup.web.design

import com.calypsan.listenup.web.ViewportFrame
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Waits for [condition], for as long as a landing takes and a little over. */
internal suspend fun awaitUntil(
    what: String,
    condition: () -> Boolean,
) {
    try {
        withTimeout(4_000) { while (!condition()) delay(16) }
    } catch (timeout: TimeoutCancellationException) {
        throw AssertionError("timed out waiting for: $what", timeout)
    }
}

/** What the lit row on this page is, by its anchor; null while none is. */
internal fun ViewportFrame.litRow(): String? =
    host.ownerDocument!!.querySelector(".land.is-lit")?.getAttribute(LANDING_ANCHOR)
