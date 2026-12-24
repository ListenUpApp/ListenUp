package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import com.calypsan.listenup.web.design.AppLink
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.nav.Route
import org.jetbrains.compose.web.dom.Em
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/** The way into a listening history from another page: its name, what it adds up to when known, and where it leads. */
@Composable
internal fun HistoryLinkRow(
    label: String,
    detail: String?,
    route: Route,
    onOpen: () -> Unit,
) {
    AppLink(href = route.toUrl(), onOpen = onOpen, attrs = { classes("hl-link-row") }) {
        Span(attrs = { classes("hl-link-ico") }) { Icon(WebIcon.Clock, size = ICON_PX) }
        Span(attrs = { classes("hl-link-t") }) {
            Text(label)
            detail?.let {
                Text(" ")
                Em { Text(it) }
            }
        }
        Span(attrs = { classes("hl-link-go") }) { Icon(WebIcon.ChevronRight, size = ICON_PX) }
    }
}

private const val ICON_PX = 18
