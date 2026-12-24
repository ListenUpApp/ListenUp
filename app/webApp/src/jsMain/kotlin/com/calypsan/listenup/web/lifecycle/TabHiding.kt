package com.calypsan.listenup.web.lifecycle

import com.calypsan.listenup.web.dom.visibilityState
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.events.Event

/**
 * Runs [save] each time the tab may be going for good, for a field that holds something not yet saved, and returns the
 * disposer.
 *
 * A hidden tab may never come back, and an unloading one is the last chance. A closing tab says both, so [save] can run
 * twice for one close, and it runs again each time a tab that did come back is hidden.
 */
internal fun onTabHiding(save: () -> Unit): () -> Unit {
    val onVisibility: (Event) -> Unit = { if (document.visibilityState == "hidden") save() }
    val onPageHide: (Event) -> Unit = { save() }
    document.addEventListener("visibilitychange", onVisibility)
    window.addEventListener("pagehide", onPageHide)
    return {
        document.removeEventListener("visibilitychange", onVisibility)
        window.removeEventListener("pagehide", onPageHide)
    }
}
