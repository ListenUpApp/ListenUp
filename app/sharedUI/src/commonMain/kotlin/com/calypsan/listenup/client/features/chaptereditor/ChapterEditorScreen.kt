package com.calypsan.listenup.client.features.chaptereditor

import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import androidx.compose.foundation.layout.consumeWindowInsets
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.Chapter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.util.rememberUnsavedWorkGuard
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineChapter
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineLane
import com.calypsan.listenup.client.playback.PlaybackManager
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorEvent
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorUiState
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorViewModel
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import com.calypsan.listenup.client.presentation.chaptereditor.DriftPreview
import com.calypsan.listenup.core.BookId
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.chapter_editor_done
import listenup.composeapp.generated.resources.chapter_editor_drift_title
import listenup.composeapp.generated.resources.chapter_editor_marker_book_word
import listenup.composeapp.generated.resources.chapter_editor_marker_part_word
import listenup.composeapp.generated.resources.chapter_editor_new_chapter_title
import listenup.composeapp.generated.resources.chapter_editor_saving
import listenup.composeapp.generated.resources.chapter_editor_subtitle
import listenup.composeapp.generated.resources.chapter_editor_subtitle_one
import listenup.composeapp.generated.resources.chapter_editor_title
import listenup.composeapp.generated.resources.chapter_editor_undo
import listenup.composeapp.generated.resources.chapter_editor_unsaved
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import com.calypsan.listenup.client.domain.chapter.chapterCount

/**
 * The chapter editor, bound to its ViewModel.
 *
 * Everything here is either navigation, transport, or a dialog — the editing itself lives in the
 * ViewModel, which is why iOS and web can reach the same behaviour without reimplementing it.
 *
 * Two things this screen is careful about. The playhead is only shown when the book being edited
 * is the book actually loaded in the player: a position borrowed from a different book would make
 * "set start at playhead" write a number from somewhere else entirely. And a dirty draft is never
 * dropped silently — the editor holds the only copy of the user's work until they save.
 *
 * @param bookId the book whose chapters are being edited.
 * @param onBack leave the editor.
 * @param viewModel scoped to [bookId]; a fresh one per book, never switched.
 * @param playbackManager transport state — whether this book is loaded, and where its playhead is.
 *   The editor only moves playback on an explicit "Play from here", through the ViewModel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChapterEditorScreen(
    bookId: String,
    onBack: () -> Unit,
    viewModel: ChapterEditorViewModel = koinViewModel(parameters = { parametersOf(bookId) }),
    playbackManager: PlaybackManager = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val timeline by playbackManager.currentTimeline.collectAsStateWithLifecycle()
    // Held as a State and never read here: the position ticks many times a second, and a read at
    // this level would redraw the whole editor on every one. Only the leaves that show the playhead
    // read it, and the actions that use it read it at the moment they run.
    val position = playbackManager.currentPositionMs.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    // Only this book's transport counts. Anything else and the playhead is not about what is on
    // screen, so it is absent rather than misleading.
    val isThisBookLoaded = timeline?.bookId == BookId(bookId)
    val playheadMs: () -> Long? =
        remember(isThisBookLoaded, position) { { if (isThisBookLoaded) position.value else null } }

    var rowAction by rememberRowAction()
    var lane by remember { mutableStateOf<TimelineLane?>(null) }

    val editing = state as? ChapterEditorUiState.Editing
    val isDirty = editing?.isDirty == true
    // Back, the toolbar arrow and an outside navigation all pass through the one guard; Discard drops
    // the draft — the only copy of the work — back to the saved chapters before leaving.
    val leave =
        rememberUnsavedWorkGuard(
            dirty = isDirty,
            onLeave = onBack,
            onDiscard = {
                viewModel.resetToSource()
                onBack()
            },
        )

    val newChapterTitle = stringResource(Res.string.chapter_editor_new_chapter_title)
    val rowMenu = rememberRowMenu(viewModel, isThisBookLoaded, newChapterTitle) { rowAction = it }

    // Open where the listener already is. A 65-hour book opened at 0:00 is technically correct and
    // useless; when this book is the one loaded, the interesting boundary is the one being heard.
    LaunchedEffect(isThisBookLoaded) {
        if (isThisBookLoaded) {
            // Not yet opened: the lane opens around the playhead on its own (TimelineLane.opening).
            lane = lane.centredOnPlayhead(position.value, editing)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ChapterEditorEvent.Saved -> {
                    onBack()
                }

                // SaveFailed already reaches the user through the global error bus; repeating it
                // here would show the same failure twice.
                is ChapterEditorEvent.SaveFailed -> {}

                is ChapterEditorEvent.Invalid -> {
                    // Read through the ViewModel rather than the captured composition value, so the
                    // number in the message describes the set that was actually refused.
                    val chapters = (viewModel.state.value as? ChapterEditorUiState.Editing)?.chapters.orEmpty()
                    chapterProblemMessage(event.problems, chapters)?.let { snackbarHostState.showSnackbar(it) }
                }
            }
        }
    }

    ListenUpScaffold(
        topBar = {
            ListenUpTopAppBar(
                title = stringResource(Res.string.chapter_editor_title),
                subtitle =
                    editing?.let { book ->
                        chapterEditorSubtitle(book.bookTitle, book.outline.chapterCount)
                    },
                onBack = leave,
                actions = {
                    IconButton(
                        onClick = viewModel::beginDrift,
                        // Nothing to interpolate between on an empty or single-chapter book.
                        enabled = editing != null && editing.chapters.size > 1 && editing.drift == null,
                    ) {
                        Icon(
                            ListenUpIcons.Timeline,
                            stringResource(Res.string.chapter_editor_drift_title),
                        )
                    }
                    IconButton(onClick = viewModel::undo, enabled = editing?.canUndo == true) {
                        Icon(ListenUpIcons.Undo, stringResource(Res.string.chapter_editor_undo))
                    }
                    EditorStatus(editing)
                    TextButton(
                        onClick = { if (isDirty) viewModel.save() else onBack() },
                        enabled = editing != null && !editing.isSaving,
                    ) {
                        Text(stringResource(Res.string.chapter_editor_done))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        ChapterEditorBody(
            state = state,
            padding = padding,
            playheadMs = playheadMs,
            hasPlayhead = isThisBookLoaded,
            lane = lane,
            onLaneChange = { lane = it },
            onPinAnchor = {
                val selected = editing?.selectedChapterId
                val at = playheadMs()
                if (selected != null && at != null) viewModel.pinAnchor(selected, at)
            },
            newChapterTitle = newChapterTitle,
            viewModel = viewModel,
            rowMenu = rowMenu,
            onEditTime = { rowAction = RowAction.EditingTime(it) },
            onEditMarker = { id, tier ->
                rowAction = RowAction.EditingMarker(ChapterMarkerEdit(id, tier, isNew = false))
            },
        )
    }

    RowActionDialogs(
        action = rowAction,
        chapterOf = { id -> editing?.run { chapters.firstOrNull { it.id == id } } },
        onAction = { rowAction = it },
        onRename = viewModel::retitle,
        onRetime = viewModel::retime,
        onDelete = viewModel::remove,
        markerSheet = { edit ->
            editing?.let { current ->
                ChapterMarkerEditor(
                    edit = edit,
                    editing = current,
                    viewModel = viewModel,
                    onDone = { rowAction = null },
                )
            }
        },
    )
}

/**
 * The marker sheet, bound to the ViewModel. A new marker is only written on Save, so dismissing it
 * leaves the book exactly as it was rather than leaving a default-named marker behind.
 */
@Composable
private fun ChapterMarkerEditor(
    edit: ChapterMarkerEdit,
    editing: ChapterEditorUiState.Editing,
    viewModel: ChapterEditorViewModel,
    onDone: () -> Unit,
) {
    val tierWord =
        stringResource(
            when (edit.tier) {
                ChapterMarkerTier.Part -> Res.string.chapter_editor_marker_part_word
                ChapterMarkerTier.Book -> Res.string.chapter_editor_marker_book_word
            },
        )
    val existing = editing.chapters.firstOrNull { it.id == edit.chapterId }?.let(edit.tier::titleOn)
    ChapterMarkerSheet(
        edit = edit,
        initialName = existing ?: editing.defaultMarkerTitle(edit.chapterId, edit.tier, tierWord),
        chapters = editing.chapters,
        partOpenings = editing.partOpenings,
        onSave = { title, startsAt, trackBelow ->
            if (edit.isNew) {
                viewModel.startMarker(edit.chapterId, edit.tier, title)
            } else {
                viewModel.saveMarker(
                    chapterId = edit.chapterId,
                    tier = edit.tier,
                    title = title,
                    toChapterId = startsAt,
                    trackBelow = trackBelow,
                )
            }
            onDone()
        },
        onRemove = {
            viewModel.removeMarker(edit.chapterId, edit.tier)
            onDone()
        },
        onDismiss = onDone,
    )
}

/**
 * A row's overflow actions: rename and delete open their dialogs through [onAction]; insert and
 * play act at once. Play is offered only while this book is the one loaded.
 */
@Composable
private fun rememberRowMenu(
    viewModel: ChapterEditorViewModel,
    canPlayFromHere: Boolean,
    newChapterTitle: String,
    onAction: (RowAction) -> Unit,
): ChapterRowMenuActions =
    remember(viewModel, canPlayFromHere, newChapterTitle) {
        ChapterRowMenuActions(
            onRename = { onAction(RowAction.Renaming(it)) },
            onInsertBelow = { id -> viewModel.insertBelow(id, newChapterTitle) },
            onPlayFromHere = viewModel::playFrom.takeIf { canPlayFromHere },
            onDelete = { onAction(RowAction.Deleting(it)) },
            onStartPart = { id ->
                onAction(RowAction.EditingMarker(ChapterMarkerEdit(id, ChapterMarkerTier.Part, isNew = true)))
            },
            onStartBook = { id ->
                onAction(RowAction.EditingMarker(ChapterMarkerEdit(id, ChapterMarkerTier.Book, isNew = true)))
            },
            onTurnTrackBelow = viewModel::turnTrackBelow,
        )
    }

/** Which of a row's dialogs is open, if any. The overflow itself is the row's own menu. */
internal sealed interface RowAction {
    val chapterId: String

    /** Editing the title. */
    data class Renaming(
        override val chapterId: String,
    ) : RowAction

    /** Confirming removal. */
    data class Deleting(
        override val chapterId: String,
    ) : RowAction

    /** Typing the start exactly. */
    data class EditingTime(
        override val chapterId: String,
    ) : RowAction

    /** Naming a new marker, or editing one. */
    data class EditingMarker(
        val edit: ChapterMarkerEdit,
    ) : RowAction {
        override val chapterId: String get() = edit.chapterId
    }
}

/** The open row dialog, if any — saveable, so a rotation reopens the dialog the user was in. */
@Composable
internal fun rememberRowAction(): MutableState<RowAction?> =
    rememberSaveable(stateSaver = RowActionSaver) { mutableStateOf(null) }

/** Saves a [RowAction] as its kind and the ids it carries; every variant is rebuilt from those alone. */
private val RowActionSaver: Saver<RowAction?, List<String>> =
    Saver(
        save = { action ->
            when (action) {
                null -> {
                    null
                }

                is RowAction.Renaming -> {
                    [RENAMING, action.chapterId]
                }

                is RowAction.Deleting -> {
                    [DELETING, action.chapterId]
                }

                is RowAction.EditingTime -> {
                    [EDITING_TIME, action.chapterId]
                }

                is RowAction.EditingMarker -> {
                    [EDITING_MARKER, action.chapterId, action.edit.tier.name, action.edit.isNew.toString()]
                }
            }
        },
        restore = { saved ->
            val chapterId = saved.getOrNull(1) ?: return@Saver null
            when (saved.firstOrNull()) {
                RENAMING -> {
                    RowAction.Renaming(chapterId)
                }

                DELETING -> {
                    RowAction.Deleting(chapterId)
                }

                EDITING_TIME -> {
                    RowAction.EditingTime(chapterId)
                }

                EDITING_MARKER -> {
                    val tier = ChapterMarkerTier.entries.firstOrNull { it.name == saved.getOrNull(2) }
                    tier?.let { markerTier ->
                        RowAction.EditingMarker(
                            ChapterMarkerEdit(
                                chapterId,
                                markerTier,
                                isNew =
                                    saved.getOrNull(3) == "true",
                            ),
                        )
                    }
                }

                else -> {
                    null
                }
            }
        },
    )

private const val RENAMING = "renaming"
private const val DELETING = "deleting"
private const val EDITING_TIME = "editing-time"
private const val EDITING_MARKER = "editing-marker"

/**
 * The dialogs a row's controls lead to.
 *
 * One nullable value rather than three booleans, so "renaming and deleting at once" is not a state
 * that can be reached — the dialogs are steps in a sequence, and the type says so.
 */
@Composable
internal fun RowActionDialogs(
    action: RowAction?,
    chapterOf: (String) -> Chapter?,
    onAction: (RowAction?) -> Unit,
    onRename: (String, String) -> Unit,
    onRetime: (String, Long) -> Unit,
    onDelete: (String) -> Unit,
    markerSheet: @Composable (ChapterMarkerEdit) -> Unit,
) {
    when (action) {
        null -> {}

        is RowAction.EditingMarker -> {
            markerSheet(action.edit)
        }

        is RowAction.EditingTime -> {
            ChapterTimeDialog(
                initialMs = chapterOf(action.chapterId)?.startTime ?: 0L,
                onConfirm = { startMs ->
                    onRetime(action.chapterId, startMs)
                    onAction(null)
                },
                onDismiss = { onAction(null) },
            )
        }

        is RowAction.Renaming -> {
            RenameChapterDialog(
                initialTitle = chapterOf(action.chapterId)?.title.orEmpty(),
                onConfirm = { title ->
                    onRename(action.chapterId, title)
                    onAction(null)
                },
                onDismiss = { onAction(null) },
            )
        }

        is RowAction.Deleting -> {
            DeleteChapterDialog(
                onConfirm = {
                    onDelete(action.chapterId)
                    onAction(null)
                },
                onDismiss = { onAction(null) },
            )
        }
    }
}

/**
 * What fills the scaffold: a spinner, a message, the empty state, or the editor itself.
 *
 * Split from [ChapterEditorScreen] so that function stays about wiring — transport, events,
 * dialogs — and this one stays about what is on screen.
 */
@Composable
private fun ChapterEditorBody(
    state: ChapterEditorUiState,
    padding: PaddingValues,
    playheadMs: () -> Long?,
    hasPlayhead: Boolean,
    lane: TimelineLane?,
    onLaneChange: (TimelineLane) -> Unit,
    onPinAnchor: () -> Unit,
    newChapterTitle: String,
    viewModel: ChapterEditorViewModel,
    rowMenu: ChapterRowMenuActions,
    onEditTime: (String) -> Unit,
    onEditMarker: (String, ChapterMarkerTier) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    when (state) {
        ChapterEditorUiState.Loading -> {
            Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) { ListenUpLoadingIndicator() }
        }

        is ChapterEditorUiState.Error -> {
            Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) { Text(state.message) }
        }

        is ChapterEditorUiState.Editing -> {
            if (state.isEmpty) {
                ChapterEditorEmptyState(
                    onAddFirst = { viewModel.addAt(playheadMs() ?: 0L, newChapterTitle) },
                    onLookUp = {},
                    modifier = Modifier.padding(padding),
                    // Lookup is not built yet. Offering a button that does nothing would be a
                    // worse dead end than the manual route the spec makes primary.
                    canLookUp = false,
                )
            } else {
                val currentLane = lane ?: TimelineLane.opening(state.bookDurationMs, playheadMs(), widthPx = 0f)
                // Consumed, so the list pane's imePadding adds only the keyboard beyond the scaffold's inset.
                Column(Modifier.padding(padding).consumeWindowInsets(padding)) {
                    if (state.changedElsewhere) {
                        ChangedElsewhereBanner(Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                    state.drift?.let { drift ->
                        DriftSheet(
                            drift = drift,
                            chapters = state.chapters,
                            hasSelection = state.selectedChapterId != null,
                            hasPlayhead = hasPlayhead,
                            onPin = onPinAnchor,
                            onApply = viewModel::applyDrift,
                            onCancel = viewModel::cancelDrift,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    ChapterEditorContent(
                        chapters = state.chapters.numbered(),
                        bookDurationMs = state.bookDurationMs,
                        lane = currentLane,
                        onLaneChange = onLaneChange,
                        isWide =
                            currentWindowAdaptiveInfoV2().windowSizeClass.isWidthAtLeastBreakpoint(
                                WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND,
                            ),
                        selectedChapterId = state.selectedChapterId,
                        playheadMs = playheadMs,
                        onSelect = viewModel::select,
                        onAddAtPlayhead = { viewModel.addAt(playheadMs() ?: 0L, newChapterTitle) },
                        rowEdits =
                            ChapterRowEdits(
                                // The row already speaks milliseconds (COARSE_NUDGE_MS); nothing scales it here.
                                onNudge = viewModel::nudge,
                                onSnapToPlayhead = { id -> playheadMs()?.let { viewModel.snapToPlayhead(id, it) } },
                                onToggleLock = viewModel::toggleLock,
                                onEditTime = onEditTime,
                            ),
                        rowMenu = rowMenu.copy(headings = state.headings, partOpenings = state.partOpenings),
                        // From the shared state, which already knows whether this book is the one in the player.
                        fileBoundaries = state.fileBoundaries,
                        // The corrected positions, drawn beside the current ones. This is the
                        // parameter the lane has always accepted and nothing ever supplied.
                        ghosts = driftGhosts(state),
                        lockedChapterIds = state.lockedChapterIds,
                        query = query,
                        onQueryChange = { query = it },
                        // Clamped between neighbours by the ViewModel, so a drag can never push a
                        // boundary past the one beside it however far the finger travels.
                        onRetime = viewModel::retime,
                        partSuggestion = state.partSuggestion,
                        markers =
                            ChapterMarkerActions(
                                headings = state.headings,
                                onEdit = onEditMarker,
                                onAcceptSuggestion = viewModel::acceptPartSuggestion,
                                onDismissSuggestion = viewModel::dismissPartSuggestion,
                            ),
                    )
                }
            }
        }
    }
}

/**
 * The previewed positions as lane markers, or nothing when there is no proposal to show.
 *
 * Numbered over the corrected set, so a ghost carries the number the chapter *would*
 * have — which is the whole question when a correction re-sorts boundaries.
 */
private fun driftGhosts(state: ChapterEditorUiState.Editing): List<TimelineChapter> {
    val ready = state.drift?.preview as? DriftPreview.Ready ?: return []
    return ready.corrected.numbered().map { [chapter, number] ->
        TimelineChapter(id = chapter.id, number = number, startMs = chapter.startTime)
    }
}

@Composable
private fun EditorStatus(editing: ChapterEditorUiState.Editing?) {
    // Nothing at all when the set is clean: a book just opened has not been "Saved", and saying so
    // would be the screen's only untrue statement.
    val label =
        when {
            editing == null -> null
            editing.isSaving -> stringResource(Res.string.chapter_editor_saving)
            editing.isDirty -> stringResource(Res.string.chapter_editor_unsaved)
            else -> null
        }
    label?.let { statusLabel ->
        Text(
            statusLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** An opened lane re-centred on the playhead; an unopened one (null) is left to open there itself. */
private fun TimelineLane?.centredOnPlayhead(
    positionMs: Long,
    editing: ChapterEditorUiState.Editing?,
): TimelineLane? = if (this == null || editing == null) this else centredOn(positionMs, editing.bookDurationMs)

/** The book and how many chapters it is said to have; nothing to count in a book of merged parts alone. */
@Composable
internal fun chapterEditorSubtitle(
    bookTitle: String,
    chapterCount: Int,
): String =
    when (chapterCount) {
        0 -> bookTitle
        1 -> stringResource(Res.string.chapter_editor_subtitle_one, bookTitle)
        else -> stringResource(Res.string.chapter_editor_subtitle, bookTitle, chapterCount)
    }
