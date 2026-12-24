package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.Li
import org.jetbrains.compose.web.dom.Nav
import org.jetbrains.compose.web.dom.Ol
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/** One page above the current one, and the way to it. */
internal class CrumbStep(
    val name: String,
    val onOpen: () -> Unit,
)

/**
 * The trail above a page: every page over it, then the page itself.
 *
 * A `<nav>` named [label] around an `<ol>`, the current page marked `aria-current`, the "›" between steps drawn as
 * pseudo-content so it is never read aloud. Every step but the last is a real control with a full-size target.
 */
@Composable
internal fun PathCrumb(
    label: String,
    steps: List<CrumbStep>,
    current: String,
) {
    Nav(attrs = {
        classes("crumb", "sd-path")
        attr("aria-label", label)
    }) {
        Ol {
            steps.forEachIndexed { index, step ->
                key(index) { Li { CrumbLink(step) } }
            }
            Li {
                Span(attrs = {
                    classes("cur")
                    attr("aria-current", "page")
                }) { Text(current) }
            }
        }
    }
}

@Composable
private fun CrumbLink(step: CrumbStep) {
    // No `href` — the trail is driven by the router — so the link is made reachable by hand: an `<a>`
    // without one is not a tab stop and ignores Enter. Same contract as the design Breadcrumb.
    A(attrs = {
        attr("role", "link")
        tabIndex(0)
        onClick { step.onOpen() }
        onKeyDown { event ->
            if (event.key == "Enter") {
                event.preventDefault()
                step.onOpen()
            }
        }
    }) { Text(step.name) }
}
