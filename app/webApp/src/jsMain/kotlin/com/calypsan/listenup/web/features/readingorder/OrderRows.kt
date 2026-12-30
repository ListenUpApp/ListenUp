package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.EmptyLook
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.MenuAction
import com.calypsan.listenup.web.design.PopupMenu
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.buttonClasses
import com.calypsan.listenup.web.features.seriesdetail.EMPTY_ORDER
import com.calypsan.listenup.web.features.seriesdetail.facts
import org.jetbrains.compose.web.dom.B
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Li
import org.jetbrains.compose.web.dom.Ol
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Button as DomButton

/** The order itself: a numbered list whose rows move by their handle, by their buttons, or by their menu. */
@Composable
internal fun OrderRows(
    state: ReadingOrderEditorUiState.Ready,
    actions: ReadingOrderEditorActions,
    undoRequest: Int,
) {
    val reorder = rememberRowReorder(state.rows, state.liftedEntryId, actions, undoRequest)
    Div(attrs = { classes("ro-books") }) {
        Div(attrs = {
            classes("ro-books-h")
            id(BOOKS_HEADING_ID)
            headingIn(reorder)
        }) {
            Text("In this order · ${state.rows.size} ")
            Span(attrs = { classes("ro-hint") }) {
                Text("— drag a handle, or focus it and use Space and the arrow keys")
            }
        }
        if (state.rows.isEmpty()) EmptyState(title = EMPTY_ORDER, look = EmptyLook.Inline)
        Ol(attrs = {
            classes("ro-rows")
            attr("aria-labelledby", BOOKS_HEADING_ID)
            rowsIn(reorder)
        }) {
            state.rows.forEachIndexed { index, row ->
                key(row.entryId) {
                    OrderRow(state, row, index, reorder, actions)
                }
            }
        }
    }
}

@Composable
private fun OrderRow(
    state: ReadingOrderEditorUiState.Ready,
    row: OrderedBookRow,
    index: Int,
    reorder: RowReorder,
    actions: ReadingOrderEditorActions,
) {
    val title = row.title
    val lastIndex = state.rows.lastIndex
    val isLifted = row.entryId == state.liftedEntryId
    Li(attrs = {
        classes("ro-row")
        if (isLifted) classes("is-lifted")
        attr(ENTRY_ATTR, row.entryId)
    }) {
        DomButton(attrs = {
            classes("ro-grip")
            attr("type", "button")
            attr("aria-label", "Move $title")
            attr("aria-pressed", isLifted.toString())
            handleOf(row.entryId, reorder)
        }) { Icon(WebIcon.DragHandle, size = HANDLE_SIZE, strokeWidth = HANDLE_DOT) }
        Span(attrs = { classes("ro-num") }) { Text(row.number.toString()) }
        Div(attrs = { classes("ro-text") }) {
            Div(attrs = { classes("ro-t") }) { Text(title) }
            Div(attrs = { classes("ro-s") }) {
                Text(facts(entryLine(row), LIFTED_HINT.takeIf { isLifted && reorder.isByKeyboard }))
            }
            if (row.part?.hasLostChapters == true) ChooseAgain(row, actions)
        }
        // Hidden where the row is too narrow for them: the menu beside them says everything they do.
        Div(attrs = { classes("ro-acts") }) {
            // One step from wherever the row is when the press lands, not from where it was drawn: a quick second press,
            // or a sync between the two, would otherwise move it by an index that no longer holds.
            RowButton("Move $title up", WebIcon.ChevronUp, enabled = index > 0) { actions.onMoveUp(row.entryId) }
            RowButton("Move $title down", WebIcon.ChevronDown, enabled = index < lastIndex) {
                actions.onMoveDown(row.entryId)
            }
            RowButton("Remove $title", WebIcon.X) { actions.onRemove(row.entryId) }
        }
        PopupMenu(
            items = rowMenu(state, row, index, actions),
            label = "Options for $title",
            icon = WebIcon.More,
            triggerClasses = buttonClasses(ButtonKind.Icon, ButtonSize.Md),
        )
    }
}

/** The book's chapters changed, so a part of it no longer says which ones it is. It still plays as it did. */
@Composable
private fun ChooseAgain(
    row: OrderedBookRow,
    actions: ReadingOrderEditorActions,
) {
    DomButton(attrs = {
        classes("ro-again")
        attr("type", "button")
        // Several parts of one book can say this at once.
        attr("aria-description", row.title)
        onClick { actions.onPartChooser(PartChooserEvent.OpenForRow(row.entryId)) }
    }) {
        Text("Chapters changed. ")
        B { Text("Choose again") }
    }
}

@Composable
private fun RowButton(
    label: String,
    icon: WebIcon,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(kind = ButtonKind.Icon, onClick = onClick, enabled = enabled, label = label) {
        Icon(icon, size = ROW_ICON_SIZE)
    }
}

private fun rowMenu(
    state: ReadingOrderEditorUiState.Ready,
    row: OrderedBookRow,
    index: Int,
    actions: ReadingOrderEditorActions,
): List<MenuAction> {
    val entryId = row.entryId
    val isFirst = index == 0
    val isLast = index == state.rows.lastIndex
    return listOfNotNull(
        MenuAction("Move up", WebIcon.ChevronUp, { actions.onMoveUp(entryId) }, enabled = !isFirst),
        MenuAction("Move down", WebIcon.ChevronDown, { actions.onMoveDown(entryId) }, enabled = !isLast),
        MenuAction("Move to top", WebIcon.ArrowUp, { actions.onMoveToTop(entryId) }, enabled = !isFirst),
        MenuAction("Move to bottom", WebIcon.ArrowDown, { actions.onMoveToBottom(entryId) }, enabled = !isLast),
        partAction(state, row, actions),
        MenuAction("Remove from order", WebIcon.X, { actions.onRemove(entryId) }),
    )
}

/** "Add part of this book…" on a book that has parts, "Edit part…" on a part, and nothing on any other. */
private fun partAction(
    state: ReadingOrderEditorUiState.Ready,
    row: OrderedBookRow,
    actions: ReadingOrderEditorActions,
): MenuAction? {
    val open = { actions.onPartChooser(PartChooserEvent.OpenForRow(row.entryId)) }
    return when {
        row.part != null -> MenuAction("Edit part…", WebIcon.Pencil, open)
        state.offersPartOf(row) -> MenuAction("Add part of this book…", WebIcon.Scissors, open)
        else -> null
    }
}

/** The attribute a row carries its entry's id in: how [RowReorder] finds a row again after it has moved. */
internal const val ENTRY_ATTR = "data-entry"

private const val BOOKS_HEADING_ID = "ro-books-heading"

private const val LIFTED_HINT = "lifted, use ↑ ↓ then Space"

private const val HANDLE_SIZE = 20

private const val HANDLE_DOT = 3.2

private const val ROW_ICON_SIZE = 18
