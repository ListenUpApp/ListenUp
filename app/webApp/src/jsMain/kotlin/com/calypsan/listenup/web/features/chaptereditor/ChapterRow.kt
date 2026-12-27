package com.calypsan.listenup.web.features.chaptereditor

import com.calypsan.listenup.client.presentation.chaptereditor.trackBelow
import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.core.ChapterTimeFormat
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.MenuAction
import com.calypsan.listenup.web.design.PopupMenu
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.disabledWhen
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.Element

/**
 * One boundary, and everything that can be done to it without leaving the list.
 *
 * The list alone has to be sufficient — the spec calls the timeline "optional spatial sugar" — so
 * every operation the editor offers is reachable from a row: nudge either way, take the playhead,
 * pin against drift, type the start exactly, insert below, play from here, rename, remove.
 *
 * The start time is rendered to the tenth of a second. A boundary is aimed at by ear, and a whole
 * second is wider than the gap the ear is judging.
 */
@Composable
internal fun ChapterRow(
    numbered: NumberedChapter,
    isSelected: Boolean,
    isLocked: Boolean,
    isPlaying: Boolean,
    playheadMs: Long?,
    onSelect: () -> Unit,
    onNudge: (Long) -> Unit,
    onSnapToPlayhead: () -> Unit,
    onToggleLock: () -> Unit,
    onEditTime: () -> Unit,
    onInsertBelow: () -> Unit,
    onPlayFrom: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onStartMarker: (ChapterMarkerTier) -> Unit,
    onTurnTrackBelow: () -> Unit,
) {
    val chapter = numbered.chapter
    Div(attrs = {
        classes("chr")
        if (isSelected) classes("on")
        // The row is not a button: it holds six of them. A click anywhere on its body selects it —
        // a mouse convenience — and the title below is the same selection as a real button, which
        // is the keyboard's way to it.
        attr("aria-current", isSelected.toString())
        // Not from the row's menu, whose items live inside the row: choosing one is not selecting it.
        onClick { event -> if ((event.target as? Element)?.closest(".menu-anchor") == null) onSelect() }
    }) {
        ChapterNumberOrMerge(numbered.number)
        Div(attrs = { classes("chr-main") }) {
            Button(attrs = {
                classes("chr-t")
                attr("type", "button")
                // On the control too: the row's own state is not announced when focus lands here.
                attr("aria-current", isSelected.toString())
                onClick { event ->
                    // The row would report it a second time on the way up.
                    event.stopPropagation()
                    onSelect()
                }
            }) { Text(chapter.title) }
            Div(attrs = { classes("chr-at") }) {
                // The time is its own control: press it to type the start to the millisecond (§7.4).
                Button(attrs = {
                    classes("chr-time")
                    attr("type", "button")
                    attr("aria-label", "Edit start time")
                    attr("title", "Edit start time")
                    onClick { event ->
                        event.stopPropagation()
                        onEditTime()
                    }
                }) { Text(ChapterTimeFormat.precise(chapter.startTime)) }
                // "NOW", not a progress bar: this says which boundary the listener is inside, which
                // is the row worth aiming at, and nothing about how far through it they are.
                if (isPlaying) Span(attrs = { classes("chr-now") }) { Text("NOW") }
            }
        }
        Div(attrs = { classes("chr-acts") }) {
            RowAction(WebIcon.Minus, "Nudge back") { onNudge(-NUDGE_MS) }
            RowAction(WebIcon.Plus, "Nudge forward") { onNudge(NUDGE_MS) }
            // ⛔ Absent, not disabled, when there is no playhead for THIS book. A position borrowed
            // from a different book would write a number from somewhere else entirely.
            if (playheadMs != null) {
                RowAction(WebIcon.Target, "Set start at playhead", onClick = onSnapToPlayhead)
                // Same rule: playing from here while another book is loaded would replace it unasked.
                RowAction(WebIcon.Play, "Play from here", onClick = onPlayFrom)
            }
            RowAction(
                icon = if (isLocked) WebIcon.Lock else WebIcon.Unlock,
                label = if (isLocked) "Unlock chapter" else "Lock chapter",
                pressed = isLocked,
                onClick = onToggleLock,
            )
            ChapterRowMenu(
                chapter = chapter,
                onRename = onRename,
                onTurnTrackBelow = onTurnTrackBelow,
                onStartMarker = onStartMarker,
                onInsertBelow = onInsertBelow,
                onDelete = onDelete,
            )
        }
    }
}

/** A row's number, or the merge mark of a chapter shown as its part's header, whose title is its name. */
@Composable
internal fun ChapterNumberOrMerge(number: Int?) {
    Span(attrs = { classes("chr-n") }) {
        if (number == null) {
            Icon(WebIcon.Merge, size = MERGE_MARK_SIZE)
            Span(attrs = { classes("sr-only") }) { Text("Merged into the part’s header") }
        } else {
            Text(number.toString())
        }
    }
}

/**
 * The row's rarer actions. A tier is absent once the chapter opens it: its marker row edits the one
 * it has.
 */
@Composable
private fun ChapterRowMenu(
    chapter: Chapter,
    onRename: () -> Unit,
    onTurnTrackBelow: () -> Unit,
    onStartMarker: (ChapterMarkerTier) -> Unit,
    onInsertBelow: () -> Unit,
    onDelete: () -> Unit,
) {
    PopupMenu(
        items =
            buildList {
                add(MenuAction("Rename chapter", WebIcon.Pencil, onRename))
                chapter.trackBelow()?.let { track ->
                    val label = if (track.isMerged) "Keep as its own chapter" else "Merge into part header"
                    add(MenuAction(label, WebIcon.Merge, onTurnTrackBelow))
                }
                if (chapter.partTitle == null) {
                    add(MenuAction("Start a part here", WebIcon.Bookmark, { onStartMarker(ChapterMarkerTier.Part) }))
                }
                if (chapter.bookTitle == null) {
                    add(MenuAction("Start a book here", WebIcon.Book, { onStartMarker(ChapterMarkerTier.Book) }))
                }
                add(MenuAction("Insert chapter below", WebIcon.Scissors, onInsertBelow))
                add(MenuAction("Delete chapter", WebIcon.Trash, onDelete, destructive = true))
            },
        label = "More actions for ${chapter.title}",
        icon = WebIcon.More,
        triggerClasses = arrayOf("chr-a"),
    )
}

/**
 * One icon-only control in a row.
 *
 * ⛔ `stopPropagation`: every one of these sits inside the row's own select handler, and without it
 * pressing Delete would also move the selection onto the row being deleted.
 */
@Composable
private fun RowAction(
    icon: WebIcon,
    label: String,
    pressed: Boolean? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(attrs = {
        classes("chr-a")
        if (pressed == true) classes("on")
        attr("type", "button")
        attr("aria-label", label)
        attr("title", label)
        if (pressed != null) attr("aria-pressed", pressed.toString())
        disabledWhen(!enabled)
        onClick { event ->
            event.stopPropagation()
            onClick()
        }
    }) { Icon(icon, size = ACTION_ICON) }
}

/** Coarse ± step, the same one the native rows use. */
internal const val NUDGE_MS = 1_000L

private const val ACTION_ICON = 16

private const val MERGE_MARK_SIZE = 16
