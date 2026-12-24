package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Header
import org.jetbrains.compose.web.dom.Section
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * A titled card.
 *
 * Book Detail is almost entirely panels — description, up-next, files, details, tags, readers —
 * so this is the layout unit of the overview tab.
 *
 * [flush] drops the body padding, which is what a panel wrapping a [DataTable] needs: the table
 * draws its own edges, and padding around it would leave the rows floating inside a border.
 *
 * [spokenCount] is what a count drawn in [trailing] means, said inside the heading for a screen
 * reader only ("Needs a match, 3 books"); the drawn count is then hidden from it. A bare "3" read
 * after the heading says nothing about what was counted.
 *
 * [toolbar] is the controls that act on the panel's content (a series' order button): at the header's trailing edge, with
 * [trailing] then beside the heading, and on a line of its own across a phone.
 *
 * [elementId] names the panel so a link or a landing can scroll to it (Book Detail's Readers, spec §2.10).
 */
@Composable
fun Panel(
    title: String? = null,
    flush: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    spokenCount: String? = null,
    elementId: String? = null,
    toolbar: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Section(attrs = {
        elementId?.let { id(it) }
        style {
            property("background", "var(--surface)")
            property("border", "1px solid var(--line)")
            property("border-radius", "var(--rad)")
            property("box-shadow", "var(--shadow-card)")
            // `clip`, not `hidden`: it clips the same, but does not make the panel a scroll
            // container — so a sticky heading inside one (a series page's group headings) sticks
            // to the page as it scrolls, rather than to a box that never scrolls.
            property("overflow", "clip")
        }
    }) {
        if (title != null) {
            PanelHeader(title, trailing, spokenCount, toolbar)
        }
        Div(attrs = {
            style { property("padding", if (flush) "0" else "18px") }
        }) {
            // Anything headed inside a titled panel sits under its H2.
            if (title != null) UnderHeading(level = PANEL_HEADING_LEVEL, content = content) else content()
        }
    }
}

/** The panel's title row: its heading, what is drawn beside it, and any controls at the trailing edge. */
@Composable
private fun PanelHeader(
    title: String,
    trailing: (@Composable () -> Unit)?,
    spokenCount: String?,
    toolbar: (@Composable () -> Unit)?,
) {
    Header(attrs = {
        if (toolbar != null) classes("pn-tools")
        style {
            property("display", "flex")
            property("align-items", "center")
            property("gap", "12px")
            // With controls in it the header may wrap, so its height is the stylesheet's.
            if (toolbar == null) {
                property("padding", "0 16px")
                // At least: a long title at 200% text wraps onto a second line.
                property("min-height", "46px")
            }
            property("border-bottom", "1px solid var(--line-2)")
        }
    }) {
        H2(attrs = {
            style {
                property("margin", "0")
                property("font-size", "0.875rem")
                property("font-weight", "700")
                property("letter-spacing", "-0.01em")
                property("color", "var(--ink)")
            }
        }) {
            Text(title)
            spokenCount?.let { Span(attrs = { classes("sr-only") }) { Text(", $it") } }
        }
        if (toolbar == null) Span(attrs = { style { property("flex", "1") } }) {}
        if (spokenCount != null && trailing != null) {
            Span(attrs = { attr("aria-hidden", "true") }) { trailing() }
        } else {
            trailing?.invoke()
        }
        toolbar?.let { Div(attrs = { classes("pn-tools-end") }) { it() } }
    }
}

private const val PANEL_HEADING_LEVEL = 2
