package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import com.calypsan.listenup.web.design.Panel
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span

/** The shape of a few days while the history is read. */
@Composable
internal fun HistorySkeleton(isOneBook: Boolean) {
    Div(attrs = { classes("hl-days") }) {
        SKELETON_ROWS.forEach { rows ->
            Div(attrs = { classes("hl-day") }) {
                Panel(flush = true) {
                    Div(attrs = { classes("hl-skel-h") }) {
                        Bar("hl-skel-day")
                        Bar("hl-skel-tot")
                    }
                    repeat(rows) {
                        Div(attrs = { classes("hl-row", "is-static") }) {
                            if (!isOneBook) Bar("hl-skel-cover")
                            Div(attrs = { classes("hl-words", "hl-skel-words") }) {
                                Bar("hl-skel-t")
                                Bar("hl-skel-l")
                                Bar("hl-skel-l")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bar(shape: String) {
    Span(attrs = { classes("skel", shape) })
}

/** Rows in each card: a day like today's, a quieter one, a fuller one. */
private val SKELETON_ROWS = [2, 1, 3]
