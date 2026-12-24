package com.calypsan.listenup.web

import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent

/**
 * Presses [key] on the browser's own keyboard, at whatever has focus, and returns once it is up again and the
 * page has drawn what it did.
 *
 * Unlike a dispatched [KeyboardEvent], this is trusted: it types into the focused field, moves focus on Tab, and closes
 * a dialog on Escape. [key] is a [KeyboardEvent.key] value that Playwright also knows — a character, or `Escape`,
 * `Enter`, `Tab`, `Backspace`.
 *
 * The request goes out on the console, and `web/test/real-keys.mjs` presses the key. Its own comment says why nothing
 * may answer back into the page; the `keyup` waited for here is the only reply there is.
 */
internal suspend fun pressRealKey(key: String) {
    val released = CompletableDeferred<Unit>()
    val onKeyUp: (Event) -> Unit = { event ->
        if (event.isTrusted && (event as KeyboardEvent).key == key) released.complete(Unit)
    }
    window.addEventListener("keyup", onKeyUp, true)
    try {
        console.log("$KEY_REQUEST$key")
        withTimeoutOrNull(KEY_TIMEOUT_MS) { released.await() }
            ?: error("Asked the runner to press '$key' and no trusted keyup came within ${KEY_TIMEOUT_MS}ms.")
        // This listener hears the `keyup` before the focused element does.
        awaitFrame()
    } finally {
        window.removeEventListener("keyup", onKeyUp, true)
    }
}

/** [pressRealKey] for each of [keys] in turn. */
internal suspend fun pressRealKeys(vararg keys: String) = keys.forEach { pressRealKey(it) }

/** The words `web/test/real-keys.mjs` listens for. */
private const val KEY_REQUEST = "##lu-press "

private const val KEY_TIMEOUT_MS = 5_000L
