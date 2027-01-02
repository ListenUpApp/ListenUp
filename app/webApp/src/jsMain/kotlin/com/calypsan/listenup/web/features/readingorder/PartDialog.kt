package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.presentation.readingorder.PartPlayOffer
import com.calypsan.listenup.client.presentation.readingorder.PartSheetUiState
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LoadingState
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.RestrictedMarker
import com.calypsan.listenup.web.design.NodeHolder
import com.calypsan.listenup.web.design.ProgressBar
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.coverUrl
import com.calypsan.listenup.web.nav.rememberSession
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/** What the dialog of a part leads to. Each of them closes it. */
internal class PartDialogActions(
    val onPlay: () -> Unit,
    val onStartOver: () -> Unit,
    val onOpenBook: (bookId: String) -> Unit,
    val onClose: () -> Unit,
)

/**
 * A part of a book has no page of its own, so this stands in for one: what it is, how far the reader is, and the way to
 * start it at the right place and to mark it as finished.
 *
 * @param entryId the part's place in its order.
 * @param book the book it is a part of, for its cover.
 */
@Composable
internal fun PartDialog(
    entryId: String,
    book: BookListItem,
    openPartDialog: OpenPartDialog,
    actions: PartDialogActions,
) {
    val session = rememberSession(entryId) { openPartDialog(entryId) }
    val state = session.state.collectAsState().value
    val close by rememberUpdatedState(actions.onClose)
    val isGone = state == PartSheetUiState.Gone
    LaunchedEffect(isGone) { if (isGone) close() }
    if (isGone) return

    var undoMark by remember(session) { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(session) { session.undoMarks.collect { undoMark = it } }
    ModalDialog(
        open = true,
        title = "Part of a book",
        onDismiss = actions.onClose,
        panelClass = "part-dlg",
        headerAction = {
            Button(kind = ButtonKind.Icon, onClick = actions.onClose, label = "Close") {
                Icon(WebIcon.X, size = CLOSE_ICON_SIZE)
            }
        },
        dismissOnOutsidePress = true,
    ) {
        when (state) {
            is PartSheetUiState.Ready -> {
                PartSummary(state, book)
                PartProgress(state)
                Div(attrs = { classes("part-acts") }) {
                    PlayPart(state, actions)
                    MarkPart(
                        state = state,
                        onMark = session.onMark,
                        onUndo =
                            undoMark?.let { takeBack ->
                                {
                                    undoMark = null
                                    takeBack()
                                }
                            },
                    )
                }
            }

            PartSheetUiState.Loading, PartSheetUiState.Gone -> {
                LoadingState()
            }
        }
    }
}

/** Its book's cover, its name, and where it is from. */
@Composable
private fun PartSummary(
    state: PartSheetUiState.Ready,
    book: BookListItem,
) {
    Div(attrs = { classes("part-book") }) {
        Cover(
            title = book.title,
            imageUrl = coverUrl(book.id.value, book.coverHash, COVER_RUNG),
            size = COVER_SIZE,
            radius = COVER_RADIUS,
            decorative = true,
            overlay = { RestrictedMarker(book.id.value, compact = true) },
        )
        Div(attrs = { classes("part-words") }) {
            P(attrs = { classes("part-t") }) { Text(state.name) }
            P(attrs = { classes("part-m") }) {
                Span(attrs = { attr("aria-hidden", "true") }) { Text(entryLine(state.note, state.chapters)) }
                Span(attrs = { classes("sr-only") }) { Text(spokenLine(state.note, state.chapters)) }
            }
        }
    }
}

/** How far the reader is. Said again when marking it changes that. */
@Composable
private fun PartProgress(state: PartSheetUiState.Ready) {
    Div(attrs = { classes("part-state") }) {
        P(attrs = { attr("role", "status") }) {
            if (state.isFinished) Icon(WebIcon.Check, size = STATE_ICON_SIZE)
            Text(state.progressLine())
        }
        (state.progress as? EntryProgressUi.InProgress)?.let { ProgressBar(value = it.fraction, decorative = true) }
    }
}

/** Play, by the word that says from where, and the way to the whole book. Play takes focus as the dialog opens. */
@Composable
private fun PlayPart(
    state: PartSheetUiState.Ready,
    actions: PartDialogActions,
) {
    val play = remember { NodeHolder() }
    LaunchedEffect(Unit) { play.element?.focus() }
    Button(
        kind = ButtonKind.Primary,
        size = ButtonSize.Lg,
        onClick = actions.onPlay,
        attrs = {
            ref { element ->
                play.element = element
                onDispose { play.element = null }
            }
        },
    ) {
        Icon(WebIcon.Play, size = ACTION_ICON_SIZE)
        Text(state.play.verb)
    }
    if (state.play == PartPlayOffer.ContinueOrStartOver) {
        Button(kind = ButtonKind.Secondary, size = ButtonSize.Lg, onClick = actions.onStartOver) { Text("Start over") }
    }
    Button(kind = ButtonKind.Secondary, size = ButtonSize.Lg, onClick = { actions.onOpenBook(state.bookId) }) {
        Text("Open ${state.bookTitle}")
    }
}

/**
 * One press marks the part and the button turns into its opposite. [onUndo] is there once it has, and puts back what
 * stood before, the place in the part included.
 */
@Composable
private fun MarkPart(
    state: PartSheetUiState.Ready,
    onMark: (isFinished: Boolean) -> Unit,
    onUndo: (() -> Unit)?,
) {
    // A book finished as a whole is marked on its own page. Whether the server takes marks is no question here: it is
    // the server this page came from.
    if (!state.offersMark) return
    val mark = remember { NodeHolder() }
    Button(
        kind = ButtonKind.Ghost,
        size = ButtonSize.Lg,
        onClick = { onMark(!state.isFinished) },
        attrs = {
            ref { element ->
                mark.element = element
                onDispose { mark.element = null }
            }
        },
    ) {
        Icon(if (state.isFinished) WebIcon.Undo else WebIcon.Check, size = ACTION_ICON_SIZE)
        Text(if (state.isFinished) "Mark as not finished" else "Mark as finished")
    }
    if (onUndo != null) {
        Button(
            kind = ButtonKind.Ghost,
            size = ButtonSize.Lg,
            onClick = {
                // This button goes, and focus with it.
                mark.element?.focus()
                onUndo()
            },
        ) { Text("Undo") }
    }
}

private const val CLOSE_ICON_SIZE = 20

private const val COVER_RUNG = 300

private const val COVER_SIZE = 84

private const val COVER_RADIUS = 10

private const val STATE_ICON_SIZE = 16

private const val ACTION_ICON_SIZE = 18
