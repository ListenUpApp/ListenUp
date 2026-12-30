package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.NodeHolder
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/** The first page for a book of several stories. */
@Composable
internal fun StoryChoices(onEvent: (PartChooserEvent) -> Unit) {
    Div(attrs = { classes("pc-stories") }) { ChooseYourself { onEvent(PartChooserEvent.ChooseChapters) } }
}

/** "Choose chapters yourself": on to the chapters. It takes focus as the page opens, and when the chapters go back to it. */
@Composable
private fun ChooseYourself(onChoose: () -> Unit) {
    val row = remember { NodeHolder() }
    LaunchedEffect(Unit) { row.element?.focus() }
    Button(attrs = {
        classes("ro-book")
        attr("type", "button")
        ref { element ->
            row.element = element
            onDispose { row.element = null }
        }
        onClick { onChoose() }
    }) {
        Icon(WebIcon.ListOrdered, size = ICON_SIZE)
        Span(attrs = { classes("ro-text") }) {
            Span(attrs = { classes("ro-t") }) { Text("Choose chapters yourself") }
            Span(attrs = { classes("ro-s") }) { Text("Any first and last chapter") }
        }
        Icon(WebIcon.ChevronRight, size = ICON_SIZE)
    }
}

private const val ICON_SIZE = 20
