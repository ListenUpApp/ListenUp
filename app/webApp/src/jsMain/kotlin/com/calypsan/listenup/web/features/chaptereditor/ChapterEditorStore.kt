package com.calypsan.listenup.web.features.chaptereditor

import com.calypsan.listenup.web.nav.RouteSession
import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorEvent
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorUiState
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterEditorViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf

/**
 * An open Chapter Editor session.
 *
 * Wider than the other edit sessions because this ViewModel takes methods rather than one sealed
 * event — the editing vocabulary IS the API, and wrapping it in a web-only event type would be a
 * second vocabulary for the same operations. The names are the ViewModel's, unchanged.
 */
@Suppress("LongParameterList")
class ChapterEditorSession(
    val state: StateFlow<ChapterEditorUiState>,
    val events: Flow<ChapterEditorEvent>,
    val onSelect: (String?) -> Unit,
    val onNudge: (String, Long) -> Unit,
    val onSnapToPlayhead: (String, Long) -> Unit,
    val onRetitle: (String, String) -> Unit,
    val onRemove: (String) -> Unit,
    val onAddAt: (Long, String) -> Unit,
    val onRetime: (String, Long) -> Unit,
    val onInsertBelow: (String, String) -> Unit,
    val onPlayFrom: (String) -> Unit,
    val onToggleLock: (String) -> Unit,
    val onBeginDrift: () -> Unit,
    val onPinAnchor: (String, Long) -> Unit,
    val onApplyDrift: () -> Unit,
    val onCancelDrift: () -> Unit,
    val onUndo: () -> Unit,
    val onResetToSource: () -> Unit,
    val onSave: () -> Unit,
    override val close: () -> Unit,
    val markers: ChapterMarkerCalls,
) : RouteSession

/** How the page gets its state. Production resolves the real ViewModel; specs hand over a state. */
typealias OpenChapterEditor = (bookId: String) -> ChapterEditorSession

/**
 * The production source: the shared [ChapterEditorViewModel], scoped to [bookId].
 *
 * ⛔ [ChapterEditorViewModel.close] is what the session's `close` reaches, via the store. The
 * ViewModel's own KDoc names this as web's responsibility: without it the `viewModelScope` outlives
 * the page and an in-flight save orphans.
 */
fun graphChapterEditor(koin: Koin): OpenChapterEditor =
    { bookId ->
        val viewModel = koin.get<ChapterEditorViewModel> { parametersOf(bookId) }
        val store = ViewModelStore().apply { put(bookId, viewModel) }
        ChapterEditorSession(
            state = viewModel.state,
            events = viewModel.events,
            onSelect = viewModel::select,
            onNudge = viewModel::nudge,
            onSnapToPlayhead = viewModel::snapToPlayhead,
            onRetitle = viewModel::retitle,
            onRemove = viewModel::remove,
            onAddAt = viewModel::addAt,
            onRetime = viewModel::retime,
            onInsertBelow = viewModel::insertBelow,
            onPlayFrom = viewModel::playFrom,
            onToggleLock = viewModel::toggleLock,
            onBeginDrift = viewModel::beginDrift,
            onPinAnchor = viewModel::pinAnchor,
            onApplyDrift = viewModel::applyDrift,
            onCancelDrift = viewModel::cancelDrift,
            onUndo = viewModel::undo,
            onResetToSource = viewModel::resetToSource,
            onSave = viewModel::save,
            markers =
                ChapterMarkerCalls(
                    onStart = viewModel::startMarker,
                    onSave = { id, tier, title, to ->
                        viewModel.saveMarker(chapterId = id, tier = tier, title = title, toChapterId = to)
                    },
                    onRemove = viewModel::removeMarker,
                    onAcceptSuggestion = viewModel::acceptPartSuggestion,
                    onDismissSuggestion = viewModel::dismissPartSuggestion,
                    onChooseTrackBelow = viewModel::chooseTrackBelow,
                    onTurnTrackBelow = viewModel::turnTrackBelow,
                ),
            close = store::clear,
        )
    }

/**
 * A chapter paired with the number it is shown with everywhere, or null when it is shown as its part's header.
 *
 * ⛔ The pairing exists so filtering cannot renumber anything. Search narrows what is shown, and
 * numbering the *visible* rows would relabel chapter 213 as chapter 1 the moment someone typed —
 * so the number travels with the chapter. Number the full set, then filter the result.
 */
class NumberedChapter(
    val chapter: Chapter,
    val number: Int?,
)

/** Pairs every chapter with its true number, before any filtering happens. */
internal fun List<Chapter>.numbered(): List<NumberedChapter> {
    val numbers = ChapterNumbers.of(this)
    return mapIndexed { i, chapter -> NumberedChapter(chapter, numbers.numberAt(i)) }
}

/** What a message calls it: "Chapter 3", or the title of a chapter without a number. */
internal val NumberedChapter.name: String get() = number?.let { "Chapter $it" } ?: chapter.title

/**
 * Narrows an already-numbered list to what the reader typed.
 *
 * Matches a title substring, case-insensitively, **or the chapter's own number typed exactly**.
 * The number is the reason search is worth having on a 311-chapter book: "213" should find chapter
 * 213, not the two hundred rows whose titles happen to contain a 2.
 *
 * A blank query is not a filter — it returns everything rather than nothing.
 */
internal fun List<NumberedChapter>.matching(query: String): List<NumberedChapter> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return this

    val asNumber = trimmed.toIntOrNull()
    return filter {
        it.chapter.title.contains(trimmed, ignoreCase = true) || (asNumber != null && it.number == asNumber)
    }
}
