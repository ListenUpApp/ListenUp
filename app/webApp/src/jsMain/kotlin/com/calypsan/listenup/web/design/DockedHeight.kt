package com.calypsan.listenup.web.design

import com.calypsan.listenup.web.dom.ResizeObserver
import com.calypsan.listenup.web.dom.borderBoxObservation
import org.w3c.dom.HTMLElement

/**
 * Keeps the custom property [name] on the document's root at this element's height, for the sheet to keep whatever
 * shares the foot of the window clear of it. Unset while it takes no room. Answers how to stop.
 */
internal fun HTMLElement.publishHeightAs(name: String): () -> Unit {
    // Not `as? HTMLElement`: that is false for an element of another window, and a frame's root is one.
    fun root() = ownerDocument?.documentElement?.unsafeCast<HTMLElement>()?.style
    val resizes =
        ResizeObserver { _, _ ->
            if (offsetHeight > 0) root()?.setProperty(name, "${offsetHeight}px") else root()?.removeProperty(name)
        }
    resizes.observe(this, borderBoxObservation())
    return {
        resizes.disconnect()
        val _ = root()?.removeProperty(name)
    }
}
