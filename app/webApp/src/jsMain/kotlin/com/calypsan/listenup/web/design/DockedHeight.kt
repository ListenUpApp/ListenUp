package com.calypsan.listenup.web.design

import com.calypsan.listenup.web.dom.ResizeObserver
import com.calypsan.listenup.web.dom.borderBoxObservation
import org.jetbrains.compose.web.attributes.AttrsScope
import org.w3c.dom.HTMLElement

/**
 * Keeps the custom property [name] on the document's root at this element's height, for the sheet to keep whatever
 * shares the foot of the window clear of it. Unset while it takes no room, and once the element is gone.
 */
internal fun AttrsScope<HTMLElement>.publishHeightAs(name: String) {
    ref { element ->
        // Not `as? HTMLElement`: that is false for an element of another window, and a frame's root is one.
        fun root() =
            element.ownerDocument
                ?.documentElement
                ?.unsafeCast<HTMLElement>()
                ?.style
        val resizes =
            ResizeObserver { _, _ ->
                val height = element.offsetHeight
                if (height > 0) root()?.setProperty(name, "${height}px") else root()?.removeProperty(name)
            }
        resizes.observe(element, borderBoxObservation())
        onDispose {
            resizes.disconnect()
            val _ = root()?.removeProperty(name)
        }
    }
}
