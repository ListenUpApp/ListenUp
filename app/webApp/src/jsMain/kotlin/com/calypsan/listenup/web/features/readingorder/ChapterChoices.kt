package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.DialogForm
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.placeholder
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Button as DomButton

/**
 * A run of chapters, chosen by its first and its last one, and its name. One chapter is a part too: Add works from the
 * first choice on.
 */
@Composable
internal fun ChapterChoices(
    state: PartChooserUiState.Chapters,
    onEvent: (PartChooserEvent) -> Unit,
) {
    val cursor = rememberChapterCursor(state)
    var hasPicked by remember { mutableStateOf(false) }

    Div(attrs = { classes("pc-cols") }) {
        PartName(state, onEvent)
        Div(attrs = { classes("pc-pane") }) {
            ChapterSearch(state, onEvent, onIntoList = cursor::focusStop)
            ChapterList(state, cursor) { index ->
                hasPicked = true
                // Choosing closes the search, so the chapter has to be found again in the whole list.
                cursor.landOn(index)
                onEvent(PartChooserEvent.PickChapter(index))
            }
        }
        Div(attrs = { classes("pc-side") }) {
            ChooserNotes(state)
            Div(attrs = { classes("pc-ends") }) {
                PartEnd.entries.forEach { end ->
                    EndButton(state, end) {
                        val chosen = if (end == PartEnd.First) state.first else state.last
                        if (chosen != null) {
                            cursor.landOn(chosen.index)
                            if (state.query.isNotEmpty()) onEvent(PartChooserEvent.ChangeQuery(""))
                        }
                        onEvent(PartChooserEvent.MoveMarker(end))
                    }
                }
            }
            FinishPart(state, onEvent)
        }
        // Silent until something is chosen here: a part opened to change it has been chosen already.
        Span(attrs = {
            classes("sr-only")
            attr("role", "status")
        }) {
            Text(
                state
                    .spokenChoice()
                    .orEmpty()
                    .takeIf { hasPicked }
                    .orEmpty(),
            )
        }
    }
}

/** What the part is called: its first chapter's name until something is typed. Enter does what the verb does. */
@Composable
private fun PartName(
    state: PartChooserUiState.Chapters,
    onEvent: (PartChooserEvent) -> Unit,
) {
    Div(attrs = { classes("pc-name") }) {
        DialogForm(enabled = state.canFinish, onSubmit = { onEvent(PartChooserEvent.Done) }) {
            Field(
                label = "Name",
                value = state.name,
                onInput = { onEvent(PartChooserEvent.Rename(it)) },
                placeholder = state.suggestedName,
                autocomplete = "off",
                // What was typed stays, to be shortened by hand.
                errorText = NAME_TOO_LONG.takeIf { state.isNameTooLong },
            )
        }
    }
}

@Composable
private fun ChapterSearch(
    state: PartChooserUiState.Chapters,
    onEvent: (PartChooserEvent) -> Unit,
    onIntoList: () -> Unit,
) {
    Div(attrs = { classes("f-box") }) {
        Icon(WebIcon.Search, size = SEARCH_ICON_SIZE, attrs = { classes("f-ico") })
        Input(type = InputType.Search) {
            classes("f-input")
            value(state.query)
            placeholder(SEARCH)
            attr("aria-label", SEARCH)
            attr("autocomplete", "off")
            attr("spellcheck", "false")
            onInput { event -> onEvent(PartChooserEvent.ChangeQuery(event.value)) }
            onKeyDown { event ->
                if (event.key == "ArrowDown") {
                    event.preventDefault()
                    onIntoList()
                }
            }
        }
    }
    // Here before there is anything to say, so a screen reader hears it when there is.
    Div(attrs = { attr("role", "status") }) {
        if (state.chapters.isEmpty()) P(attrs = { classes("ro-note") }) { Text("No chapters match that search.") }
    }
}

/** What is worth knowing about the choice: that the chapters are used elsewhere, or have to be chosen again. */
@Composable
private fun ChooserNotes(state: PartChooserUiState.Chapters) {
    Div(attrs = {
        classes("pc-notes")
        attr("role", "status")
    }) {
        [ifLost(state), overlapLine(state.overlaps)].filterNotNull().forEach { line ->
            P(attrs = { classes("ro-note") }) { Text(line) }
        }
    }
}

private fun ifLost(state: PartChooserUiState.Chapters): String? = "Chapters changed.".takeIf { state.hasLostChapters }

/** One end of the part. The one the next chapter sets is pressed. */
@Composable
private fun EndButton(
    state: PartChooserUiState.Chapters,
    end: PartEnd,
    onChoose: () -> Unit,
) {
    val isNext = state.marker == end
    DomButton(attrs = {
        classes("pc-end")
        if (isNext) classes("is-on")
        attr("type", "button")
        attr("aria-pressed", isNext.toString())
        onClick { onChoose() }
    }) {
        Span(attrs = { classes("pc-end-k") }) { Text(end.label) }
        Span(attrs = { classes("pc-end-v") }) { Text(state.chosenAt(end)) }
    }
}

@Composable
private fun FinishPart(
    state: PartChooserUiState.Chapters,
    onEvent: (PartChooserEvent) -> Unit,
) {
    Div(attrs = { classes("pc-finish") }) {
        Span(attrs = { classes("pc-total") }) { Text(state.progressLine()) }
        Div(attrs = { classes("pc-acts") }) {
            Button(
                kind = ButtonKind.Ghost,
                size = ButtonSize.Lg,
                onClick = { onEvent(PartChooserEvent.Close) },
                attrs = { classes("pc-cancel") },
            ) { Text("Cancel") }
            FinishButton(state.purpose.verb, state.canFinish, state.isSaving) { onEvent(PartChooserEvent.Done) }
        }
    }
}

/** The chooser's verb. Not disabled while it can't be pressed: saving would drop the focus it holds. */
@Composable
internal fun FinishButton(
    label: String,
    canFinish: Boolean,
    isSaving: Boolean,
    onFinish: () -> Unit,
) {
    Button(
        kind = ButtonKind.Primary,
        size = ButtonSize.Lg,
        onClick = onFinish,
        pressable = canFinish,
        attrs = { if (isSaving) attr("aria-busy", "true") },
    ) { Text(label) }
}

private const val SEARCH = "Search chapters"

private const val SEARCH_ICON_SIZE = 18
