package com.calypsan.listenup.web.features.chaptereditor

import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.shell.KeyPriority
import com.calypsan.listenup.web.shell.WindowKeyHandler
import com.calypsan.listenup.web.shell.isEditableTarget
import org.w3c.dom.events.KeyboardEvent
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineLane
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineChapter
import com.calypsan.listenup.client.presentation.chaptereditor.DriftPreview
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorUiState
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import com.calypsan.listenup.web.design.EmptyLook
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.disabledWhen
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.features.match.chaptersText

/**
 * The chapter editor — every boundary in a book, and everything that can be done to one.
 *
 * Pure in [state]; the store wiring lives one level up. The editing itself lives in the shared
 * `ChapterEditorViewModel`, which is the whole reason this page can exist without reimplementing
 * drift correction, validation, or the draft.
 *
 * **This is the list, not the timeline.** The native editor pairs the list with a minimap and a
 * detail lane; the spec calls those "optional spatial sugar" and requires the list alone to be
 * sufficient. So every operation is reachable from a row, and the lane is not part of this page.
 *
 * Two things it is careful about. The playhead is only offered when the book being edited is the
 * one actually loaded in the player — a position borrowed from another book would write a number
 * from somewhere else entirely. And a dirty draft is never dropped silently: this page holds the
 * only copy of the reader's work until they save.
 */
@Composable
fun ChapterEditorPage(
    state: ChapterEditorUiState,
    playheadMs: Long?,
    onSelect: (String?) -> Unit,
    onNudge: (String, Long) -> Unit,
    onSnapToPlayhead: (String, Long) -> Unit,
    onRetitle: (String, String) -> Unit,
    onRemove: (String) -> Unit,
    onAddAt: (Long, String) -> Unit,
    onRetime: (String, Long) -> Unit,
    onInsertBelow: (String, String) -> Unit,
    onPlayFrom: (String) -> Unit,
    onToggleLock: (String) -> Unit,
    onBeginDrift: () -> Unit,
    onPinAnchor: (String, Long) -> Unit,
    onApplyDrift: () -> Unit,
    onCancelDrift: () -> Unit,
    onUndo: () -> Unit,
    onSave: () -> Unit,
    onLeave: () -> Unit,
    problem: String? = null,
    markers: ChapterMarkerCalls,
) {
    Div(attrs = { classes("ched") }) {
        when (state) {
            ChapterEditorUiState.Loading -> {
                PageHeader(title = EDIT_CHAPTERS)
                Div(attrs = { classes("skel", "ched-skel") })
            }

            is ChapterEditorUiState.Error -> {
                PageHeader(title = EDIT_CHAPTERS)
                EmptyState(title = "These chapters can't be shown", body = state.message) {
                    Button(kind = ButtonKind.Secondary, onClick = { onLeave() }) { Text("Back to the book") }
                }
            }

            is ChapterEditorUiState.Editing -> {
                EditingContent(
                    state = state,
                    playheadMs = playheadMs,
                    onSelect = onSelect,
                    onNudge = onNudge,
                    onSnapToPlayhead = onSnapToPlayhead,
                    onRetitle = onRetitle,
                    onRemove = onRemove,
                    onAddAt = onAddAt,
                    onRetime = onRetime,
                    onInsertBelow = onInsertBelow,
                    onPlayFrom = onPlayFrom,
                    onToggleLock = onToggleLock,
                    onBeginDrift = onBeginDrift,
                    onPinAnchor = onPinAnchor,
                    onApplyDrift = onApplyDrift,
                    onCancelDrift = onCancelDrift,
                    onUndo = onUndo,
                    onSave = onSave,
                    onLeave = onLeave,
                    problem = problem,
                    markers = markers,
                )
            }
        }
    }
}

@Composable
private fun EditingContent(
    state: ChapterEditorUiState.Editing,
    playheadMs: Long?,
    onSelect: (String?) -> Unit,
    onNudge: (String, Long) -> Unit,
    onSnapToPlayhead: (String, Long) -> Unit,
    onRetitle: (String, String) -> Unit,
    onRemove: (String) -> Unit,
    onAddAt: (Long, String) -> Unit,
    onRetime: (String, Long) -> Unit,
    onInsertBelow: (String, String) -> Unit,
    onPlayFrom: (String) -> Unit,
    onToggleLock: (String) -> Unit,
    onBeginDrift: () -> Unit,
    onPinAnchor: (String, Long) -> Unit,
    onApplyDrift: () -> Unit,
    onCancelDrift: () -> Unit,
    onUndo: () -> Unit,
    onSave: () -> Unit,
    onLeave: () -> Unit,
    problem: String?,
    markers: ChapterMarkerCalls,
) {
    var query by remember { mutableStateOf("") }
    var rowAction by remember { mutableStateOf<RowAction?>(null) }
    var lane by remember { mutableStateOf<TimelineLane?>(null) }

    EditorKeys(
        chapters = state.chapters,
        selectedChapterId = state.selectedChapterId,
        // A dialog owns the keyboard while it is open: arrows move its caret, not a boundary.
        enabled = rowAction == null,
        onNudge = onNudge,
        onSelect = onSelect,
    )

    EditorHeader(state, onUndo, onBeginDrift, onSave, onLeave)

    EditorNotices(changedElsewhere = state.changedElsewhere, problem = problem)

    state.drift?.let { drift ->
        DriftPanel(
            drift = drift,
            chapters = state.chapters,
            selectedChapterId = state.selectedChapterId,
            playheadMs = playheadMs,
            onPin = {
                val selected = state.selectedChapterId
                if (selected != null && playheadMs != null) onPinAnchor(selected, playheadMs)
            },
            onApply = onApplyDrift,
            onCancel = onCancelDrift,
        )
    }

    if (state.isEmpty) {
        NoChapters(playheadMs, onAddAt)
        return
    }

    state.partSuggestion?.takeIf { query.isBlank() }?.let { PartSuggestionStrip(it, markers) }

    // Numbered against the FULL set, then filtered — see [numbered].
    val all = state.chapters.numbered()
    val shown = all.matching(query)

    Div(attrs = { classes("ched-body") }) {
        ChapterTimeline(
            state = state,
            // Opened around the playhead when this book is playing, else at the start.
            lane = lane ?: TimelineLane.opening(state.bookDurationMs, playheadMs, widthPx = 0f),
            onLaneChange = { lane = it },
            playheadMs = playheadMs,
            ghosts = driftGhosts(state),
            onRetime = onRetime,
        )
        Div(attrs = { classes("ched-listpane") }) {
            Div(attrs = { classes("ched-tools") }) {
                Field(
                    label = "Jump to title…",
                    value = query,
                    onInput = { query = it },
                    leading = WebIcon.Search,
                    id = "ched-search",
                )
                if (playheadMs != null) {
                    Button(
                        kind = ButtonKind.Secondary,
                        onClick = { onAddAt(playheadMs, NEW_CHAPTER_TITLE) },
                        attrs = {
                            classes("ched-add")
                        },
                    ) {
                        Icon(WebIcon.Plus, size = SMALL_ICON)
                        Text("Add chapter at playhead")
                    }
                }
            }

            if (shown.isEmpty()) {
                EmptyState(title = "No chapters match “$query”.", look = EmptyLook.Inline)
            } else {
                Div(attrs = {
                    classes("ched-list")
                    attr("role", "list")
                }) {
                    shown.forEach { numbered ->
                        key(numbered.chapter.id) {
                            // A search result is a flat set: a marker says where a chapter sits in
                            // the book, and the rows around it have been filtered away.
                            if (query.isBlank()) {
                                ChapterMarkerRows(
                                    numbered.chapter,
                                    markers,
                                ) { rowAction = it }
                            }
                            ChapterRow(
                                numbered = numbered,
                                isSelected = numbered.chapter.id == state.selectedChapterId,
                                isLocked = numbered.chapter.id in state.lockedChapterIds,
                                isPlaying = playheadMs != null && numbered.chapter.holds(playheadMs),
                                playheadMs = playheadMs,
                                onSelect = { onSelect(numbered.chapter.id) },
                                onNudge = { delta -> onNudge(numbered.chapter.id, delta) },
                                onSnapToPlayhead = { playheadMs?.let { onSnapToPlayhead(numbered.chapter.id, it) } },
                                onToggleLock = { onToggleLock(numbered.chapter.id) },
                                onEditTime = { rowAction = RowAction.EditingTime(numbered.chapter.id) },
                                onInsertBelow = { onInsertBelow(numbered.chapter.id, NEW_CHAPTER_TITLE) },
                                onPlayFrom = { onPlayFrom(numbered.chapter.id) },
                                onRename = { rowAction = RowAction.Renaming(numbered.chapter.id) },
                                onDelete = { rowAction = RowAction.Deleting(numbered.chapter.id) },
                                onStartMarker = { tier ->
                                    rowAction = RowAction.NamingMarker(numbered.chapter.id, tier, isNew = true)
                                },
                                onTurnTrackBelow = { markers.onTurnTrackBelow(numbered.chapter.id) },
                            )
                        }
                    }
                }
            }
        }
    }

    RowActionDialogs(
        action = rowAction,
        state = state,
        onAction = { rowAction = it },
        onRetitle = onRetitle,
        onRetime = onRetime,
        onRemove = onRemove,
        markers = markers,
    )
}

/** The two things said above the list: the set changed elsewhere, and a refused save. */
@Composable
private fun EditorNotices(
    changedElsewhere: Boolean,
    problem: String?,
) {
    if (changedElsewhere) {
        Div(attrs = {
            classes("ched-elsewhere")
            attr("role", "status")
            attr("aria-live", "polite")
        }) {
            Span(attrs = { classes("ched-elsewhere-t") }) { Text("Chapters changed on another device") }
            Span(attrs = { classes("ched-elsewhere-b") }) { Text("Your edits are kept. Review before saving.") }
        }
    }

    // ⛔ `role="alert"`, not a passing toast. A refused save means nothing left the device and the
    // reader has to fix a specific row — a message that disappears on its own takes the row number
    // with it.
    problem?.let {
        P(attrs = {
            classes("ched-problem")
            attr("role", "alert")
        }) { Text(it) }
    }
}

/**
 * A row's dialogs, one at a time — [action] is a single nullable value so "renaming and deleting at
 * once" cannot be reached. [onAction] closes (null) or moves between them.
 */
@Composable
private fun RowActionDialogs(
    action: RowAction?,
    state: ChapterEditorUiState.Editing,
    onAction: (RowAction?) -> Unit,
    onRetitle: (String, String) -> Unit,
    onRetime: (String, Long) -> Unit,
    onRemove: (String) -> Unit,
    markers: ChapterMarkerCalls,
) {
    val chapters = state.chapters
    when (action) {
        null -> {}

        is RowAction.NamingMarker -> {
            MarkerNaming(action, state, markers, onDone = { onAction(null) })
        }

        is RowAction.MovingMarker -> {
            MarkerMoveDialog(
                tier = action.tier,
                chapters = chapters,
                onPick = { target ->
                    // Moved under the name it has: the one verb sets both.
                    chapters.firstOrNull { it.id == action.chapterId }?.let(action.tier::titleOn)?.let { title ->
                        markers.onSave(action.chapterId, action.tier, title, target)
                    }
                    onAction(null)
                },
                onDismiss = { onAction(null) },
            )
        }

        is RowAction.Renaming -> {
            RenameChapterDialog(
                initialTitle =
                    chapters
                        .firstOrNull { it.id == action.chapterId }
                        ?.title
                        .orEmpty(),
                onConfirm = {
                    onRetitle(action.chapterId, it)
                    onAction(null)
                },
                onDismiss = { onAction(null) },
            )
        }

        is RowAction.EditingTime -> {
            ChapterTimeDialog(
                initialMs = chapters.firstOrNull { it.id == action.chapterId }?.startTime ?: 0L,
                onConfirm = {
                    onRetime(action.chapterId, it)
                    onAction(null)
                },
                onDismiss = { onAction(null) },
            )
        }

        is RowAction.Deleting -> {
            DeleteChapterDialog(
                onConfirm = {
                    onRemove(action.chapterId)
                    onAction(null)
                },
                onDismiss = { onAction(null) },
            )
        }
    }
}

/** The name dialog, bound: a new marker opens on its default and is only written on confirm. */
@Composable
private fun MarkerNaming(
    action: RowAction.NamingMarker,
    state: ChapterEditorUiState.Editing,
    markers: ChapterMarkerCalls,
    onDone: () -> Unit,
) {
    val current = state.chapters.firstOrNull { it.id == action.chapterId }?.let(action.tier::titleOn)
    MarkerNameDialog(
        tier = action.tier,
        isNew = action.isNew,
        initialName = current ?: state.defaultMarkerTitle(action.chapterId, action.tier, action.tier.word),
        onConfirm = { name ->
            if (action.isNew) {
                markers.onStart(action.chapterId, action.tier, name)
            } else {
                // Renamed where it stands: the one verb sets both.
                markers.onSave(action.chapterId, action.tier, name, action.chapterId)
            }
            onDone()
        },
        onDismiss = onDone,
    )
}

/** The book and how many chapters it is said to have; nothing to count in a book of merged parts alone. */
private fun headerSubtitle(state: ChapterEditorUiState.Editing): String =
    when (val count = ChapterNumbers.of(state.chapters).count) {
        0 -> state.bookTitle
        else -> "${state.bookTitle} · ${chaptersText(count)}"
    }

/** The book, what state the draft is in, and the four things that act on the whole set. */
@Composable
private fun EditorHeader(
    state: ChapterEditorUiState.Editing,
    onUndo: () -> Unit,
    onBeginDrift: () -> Unit,
    onSave: () -> Unit,
    onLeave: () -> Unit,
) {
    PageHeader(
        title = EDIT_CHAPTERS,
        details = {
            Div(attrs = { classes("ched-sub") }) {
                Text(headerSubtitle(state))
                // Unsaved and Saving are the same slot: they are the same fact at two moments, and
                // showing both at once would say the draft is unsaved and being saved.
                if (state.isSaving) {
                    Span(attrs = { classes("ched-status") }) { Text("Saving…") }
                } else if (state.isDirty) {
                    Span(attrs = { classes("ched-status", "on") }) { Text("Unsaved") }
                }
            }
        },
        actions = {
            Div(attrs = { classes("ched-acts") }) {
                Button(kind = ButtonKind.Secondary, onClick = { onLeave() }) { Text("Back") }
                Button(
                    kind = ButtonKind.Secondary,
                    onClick = { onBeginDrift() },
                    attrs = {
                        // Nothing to interpolate between on an empty or single-chapter book.
                        disabledWhen(state.chapters.size <= 1 || state.drift != null)
                    },
                ) { Text("Fix drift") }
                Button(
                    kind = ButtonKind.Secondary,
                    onClick = { onUndo() },
                    enabled = state.canUndo,
                ) { Text("Undo") }
                Button(
                    kind = ButtonKind.Primary,
                    onClick = { onSave() },
                    enabled = !(state.isSaving || !state.isDirty),
                ) { Text("Save chapters") }
            }
        },
    )
}

/**
 * A book that was never chaptered.
 *
 * "Never stranded": the way out is a boundary the reader can add by hand, right here, rather than
 * a dead end that waits for a scraper to do better next time.
 */
@Composable
private fun NoChapters(
    playheadMs: Long?,
    onAddAt: (Long, String) -> Unit,
) {
    EmptyState(
        title = "No chapters yet",
        body = "This book was never chaptered. Play it to where a chapter starts, then add your first boundary.",
        look = EmptyLook.Inset,
    ) {
        if (playheadMs != null) {
            Button(kind = ButtonKind.Primary, onClick = {
                onAddAt(playheadMs, NEW_CHAPTER_TITLE)
            }) { Text("Add first chapter at playhead") }
        } else {
            EmptyState(title = "Play this book to place the first boundary.", look = EmptyLook.Inline)
        }
    }
}

/** Whether [at] falls inside this chapter — which boundary the listener is currently inside. */
private fun Chapter.holds(at: Long): Boolean = at >= startTime && at < startTime + duration

internal const val NEW_CHAPTER_TITLE = "New chapter"

private const val SMALL_ICON = 16

/**
 * The drift preview's corrected positions as lane markers, or none while there is no proposal to
 * show. Numbered in the corrected set, so a ghost carries the number it would have.
 */
private fun driftGhosts(state: ChapterEditorUiState.Editing): List<TimelineChapter> {
    val ready = state.drift?.preview as? DriftPreview.Ready ?: return []
    return ready.corrected.numbered().map {
        TimelineChapter(id = it.chapter.id, number = it.number, startMs = it.chapter.startTime)
    }
}

/** A fine nudge — Shift with an arrow key — a tenth of the coarse step (spec §7.8). */
private const val FINE_NUDGE_MS = 100L

/**
 * The editor's keyboard (spec §7.8): ← / → nudge the selected boundary by a second, a tenth with
 * Shift; `[` / `]` step the selection to the previous or next chapter.
 *
 * ⛔ Ignored while focus is in a text field — typing a title must never move a boundary — and while
 * [enabled] is false because a dialog has the keyboard.
 */
@Composable
private fun EditorKeys(
    chapters: List<Chapter>,
    selectedChapterId: String?,
    enabled: Boolean,
    onNudge: (String, Long) -> Unit,
    onSelect: (String?) -> Unit,
) {
    val targets = KeyTargets(chapters, selectedChapterId, enabled, onNudge, onSelect)
    // Page priority: on this page ← / → nudge a boundary, never skip the audio (spec §5.8's one dispatcher).
    WindowKeyHandler(KeyPriority.Page) { event -> targets.handle(event) }
}

/** What a key press acts on, read fresh for every press. */
private class KeyTargets(
    val chapters: List<Chapter>,
    val selectedChapterId: String?,
    val enabled: Boolean,
    val onNudge: (String, Long) -> Unit,
    val onSelect: (String?) -> Unit,
) {
    /** Acts on [event]; true when the press was the editor's. */
    fun handle(event: KeyboardEvent): Boolean {
        if (!enabled || isEditableTarget(event.target)) return false
        val selected = selectedChapterId
        val index = chapters.indexOfFirst { it.id == selected }
        val step = if (event.shiftKey) FINE_NUDGE_MS else NUDGE_MS
        val target =
            when (event.key) {
                "ArrowLeft", "ArrowRight" -> {
                    // The editor's keys while it is open, even with nothing selected: an arrow here never skips the
                    // audio. With nothing to nudge, the browser keeps its own use of the key (scrolling).
                    selected?.let {
                        onNudge(it, if (event.key == "ArrowLeft") -step else step)
                        event.preventDefault()
                    }
                    return true
                }

                "]" -> {
                    chapters.getOrNull(if (index < 0) 0 else index + 1)
                }

                "[" -> {
                    chapters.getOrNull(if (index < 0) chapters.lastIndex else index - 1)
                }

                else -> {
                    return false
                }
            }
        target?.let { onSelect(it.id) }
        return true
    }
}

private const val EDIT_CHAPTERS = "Edit chapters"
