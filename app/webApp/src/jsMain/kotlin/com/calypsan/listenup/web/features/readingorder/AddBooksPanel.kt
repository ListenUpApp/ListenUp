package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LoadingState
import com.calypsan.listenup.web.design.Panel
import com.calypsan.listenup.web.design.RovingAxis
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.focusSibling
import com.calypsan.listenup.web.design.rovingTarget
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Button as DomButton

/**
 * "Add books": the books of the series and everything under it, and once something is searched for, those of the rest
 * of the library, to choose and add at the end. Always there beside the order, so what was searched for and chosen is
 * forgotten only when the editor closes.
 */
@Composable
internal fun AddBooksPanel(
    state: AddBooksUiState,
    actions: ReadingOrderEditorActions,
) {
    val clear by rememberUpdatedState(actions.onClearBooks)
    DisposableEffect(Unit) { onDispose { clear() } }

    Div(attrs = { classes("ro-add") }) {
        Panel(title = "Add books") {
            when (state) {
                AddBooksUiState.Loading -> LoadingState()
                is AddBooksUiState.Ready -> BookChoices(state, actions)
            }
        }
    }
}

@Composable
private fun BookChoices(
    state: AddBooksUiState.Ready,
    actions: ReadingOrderEditorActions,
) {
    Div(attrs = { classes("ro-add-body") }) {
        BookSearch(state, actions.onBookQuery)
        state.groups.forEach { group ->
            key(group.key) {
                BookGroup(group.heading(state.seriesName), group.books, AddableBookUi::detail, actions)
            }
        }
        // Whether the server takes these is no question here: it is the server this page came from.
        state.restOfLibrary?.books?.takeIf { it.isNotEmpty() }?.let { books ->
            BookGroup("From the rest of your library", books, AddableBookUi::detailFromElsewhere, actions)
        }
        Button(
            kind = ButtonKind.Primary,
            onClick = actions.onAddBooks,
            // Not `enabled`: adding empties the count, and a disabled button would drop the focus it holds.
            pressable = state.selectedCount > 0,
            attrs = { classes("ro-add-go") },
        ) { Text(addLabel(state)) }
    }
}

@Composable
private fun BookSearch(
    state: AddBooksUiState.Ready,
    onQuery: (String) -> Unit,
) {
    val prompt = "Search your library"
    val foundNothing = state.groups.isEmpty() && state.restOfLibrary?.books.isNullOrEmpty()
    Div(attrs = { classes("f-box") }) {
        Icon(WebIcon.Search, size = SEARCH_ICON_SIZE, attrs = { classes("f-ico") })
        Input(type = InputType.Search) {
            classes("f-input")
            value(state.query)
            attr("placeholder", prompt)
            attr("aria-label", prompt)
            attr("autocomplete", "off")
            attr("spellcheck", "false")
            onInput { event -> onQuery(event.value) }
        }
    }
    // Here before there is anything to say, so a screen reader hears it when there is.
    Div(attrs = { attr("role", "status") }) {
        if (foundNothing && state.query.isNotBlank()) {
            P(attrs = { classes("ro-note") }) { Text("No books match that search.") }
        }
    }
}

@Composable
private fun BookGroup(
    heading: String,
    books: List<AddableBookUi>,
    detailOf: (AddableBookUi) -> String,
    actions: ReadingOrderEditorActions,
) {
    Div(attrs = {
        classes("ro-add-group")
        attr("role", "group")
        attr("aria-label", heading)
    }) {
        // The group's name already says it; this is for the eye.
        Span(attrs = {
            classes("ro-add-h")
            attr("aria-hidden", "true")
        }) { Text(heading) }
        books.forEach { book ->
            key(book.book.id.value) {
                BookChoice(book, detailOf(book), actions.onToggleBook)
                if (book.isSelected && book.hasParts) HowMuch(book, actions)
            }
        }
    }
}

@Composable
private fun BookChoice(
    book: AddableBookUi,
    detail: String,
    onToggle: (String) -> Unit,
) {
    val isChecked = book.isSelected || !book.isSelectable
    DomButton(attrs = {
        classes("ro-book")
        if (!book.isSelectable) {
            classes("is-in")
            attr("aria-disabled", "true")
        }
        attr("type", "button")
        attr("role", "checkbox")
        attr("aria-checked", isChecked.toString())
        onClick { if (book.isSelectable) onToggle(book.book.id.value) }
    }) {
        TickBox(isChecked)
        Span(attrs = { classes("ro-text") }) {
            Span(attrs = { classes("ro-t") }) { Text(book.book.title) }
            if (detail.isNotEmpty()) Span(attrs = { classes("ro-s") }) { Text(detail) }
        }
    }
}

/** The box of a row that is ticked by pressing it. The row itself says whether it is. */
@Composable
internal fun TickBox(isTicked: Boolean) {
    Span(attrs = { classes("ro-box") }) {
        if (isTicked) Icon(WebIcon.Check, size = CHECK_ICON_SIZE, strokeWidth = CHECK_STROKE)
    }
}

/**
 * Under a chosen book: the whole of it, or parts of it. One Tab stop. The arrows only move between the two, since the
 * second one opens the chooser.
 */
@Composable
private fun HowMuch(
    book: AddableBookUi,
    actions: ReadingOrderEditorActions,
) {
    val id = book.book.id.value
    val isWhole = book.partNames.isEmpty()
    Div(attrs = {
        classes("ro-much")
        attr("role", "radiogroup")
        attr("aria-label", "How much of it")
    }) {
        AmountChoice(0, "Whole book", isChecked = isWhole, onChoose = { if (!isWhole) actions.onChooseWholeBook(id) })
        AmountChoice(
            position = 1,
            title = if (isWhole) "Choose parts…" else partCount(book.partNames.size),
            isChecked = !isWhole,
            names = book.partNames,
            onChoose = { actions.onPartChooser(PartChooserEvent.OpenForBook(id)) },
        )
    }
}

/** One of the two amounts, at [position]. With the [names] of the parts chosen, choosing it again changes them. */
@Composable
private fun AmountChoice(
    position: Int,
    title: String,
    isChecked: Boolean,
    names: List<String> = [],
    onChoose: () -> Unit,
) {
    DomButton(attrs = {
        classes("ro-book")
        attr("type", "button")
        attr("role", "radio")
        attr("aria-checked", isChecked.toString())
        tabIndex(if (isChecked) 0 else -1)
        onClick { onChoose() }
        onKeyDown { event ->
            val next =
                rovingTarget(event.key, position, AMOUNTS, RovingAxis.Vertical)
                    ?: rovingTarget(event.key, position, AMOUNTS, RovingAxis.Horizontal)
            next?.let {
                event.preventDefault()
                event.currentTarget.focusSibling(":scope > [role=radio]", it)
            }
        }
    }) {
        Span(attrs = { classes("ro-radio") })
        Span(attrs = { classes("ro-text") }) {
            Span(attrs = { classes("ro-t") }) { Text(title) }
            if (names.isNotEmpty()) Span(attrs = { classes("ro-s") }) { Text(names.joinToString()) }
        }
        if (names.isNotEmpty()) Span(attrs = { classes("ro-change") }) { Text("Change") }
    }
}

/** The whole book, or parts of it. */
private const val AMOUNTS = 2

private const val SEARCH_ICON_SIZE = 18

private const val CHECK_ICON_SIZE = 14

private const val CHECK_STROKE = 3.0
