package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.NodeHolder
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.features.seriesdetail.facts
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H3
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import com.calypsan.listenup.web.design.Button as DesignButton

/**
 * The first page for a book that looks like a collection: its stories to tick, several at once, and before them the way
 * to any other run of chapters.
 */
@Composable
internal fun StoryChoices(
    state: PartChooserUiState.Stories,
    onEvent: (PartChooserEvent) -> Unit,
) {
    Div(attrs = { classes("pc-stories") }) {
        ChooseYourself { onEvent(PartChooserEvent.ChooseChapters) }
        StoryList(state, onEvent)
    }
    Div(attrs = { classes("pc-foot") }) {
        // Null where the book isn't in the order as a whole, and so can't leave it.
        state.bookLeaves?.let { leaves ->
            TickRow("Take the whole book out of the order", detail = null, isTicked = leaves) {
                onEvent(PartChooserEvent.TakeBookOut(!leaves))
            }
        }
        Div(attrs = { classes("pc-acts") }) {
            FinishButton(state.finishLabel(), state.canFinish, state.isSaving) { onEvent(PartChooserEvent.Done) }
        }
    }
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

@Composable
private fun StoryList(
    state: PartChooserUiState.Stories,
    onEvent: (PartChooserEvent) -> Unit,
) {
    val heading = storiesHeading(state.stories.size)
    val isEveryChosen = state.chosenCount == state.stories.size
    Div(attrs = { classes("pc-stories-h") }) {
        H3(attrs = { classes("ro-add-h") }) { Text(heading) }
        DesignButton(
            kind = ButtonKind.Ghost,
            size = ButtonSize.Sm,
            onClick = { onEvent(PartChooserEvent.SelectAllStories(isChosen = !isEveryChosen)) },
        ) { Text(if (isEveryChosen) "Select none" else "Select all") }
    }
    Div(attrs = {
        attr("role", "group")
        attr("aria-label", heading)
    }) {
        state.stories.forEach { story ->
            key(story.index) {
                TickRow(
                    title = story.name,
                    detail = facts(story.chapters?.let(::chaptersShort), shortLength(story.durationMs)),
                    isTicked = story.isChosen,
                ) { onEvent(PartChooserEvent.ToggleStory(story.index)) }
            }
        }
    }
}

@Composable
private fun TickRow(
    title: String,
    detail: String?,
    isTicked: Boolean,
    onToggle: () -> Unit,
) {
    Button(attrs = {
        classes("ro-book")
        attr("type", "button")
        attr("role", "checkbox")
        attr("aria-checked", isTicked.toString())
        onClick { onToggle() }
    }) {
        TickBox(isTicked)
        Span(attrs = { classes("ro-text") }) {
            Span(attrs = { classes("ro-t") }) { Text(title) }
            detail?.let { Span(attrs = { classes("ro-s") }) { Text(it) } }
        }
    }
}

private const val ICON_SIZE = 20
