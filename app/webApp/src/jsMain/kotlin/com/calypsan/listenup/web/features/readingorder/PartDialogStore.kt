package com.calypsan.listenup.web.features.readingorder

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.readingorder.PartSheetUiState
import com.calypsan.listenup.client.presentation.readingorder.PartSheetViewModel
import com.calypsan.listenup.web.nav.RouteSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf

/** One part of a book, opened from a reading order. */
class PartDialogSession(
    val state: StateFlow<PartSheetUiState>,
    /** The way to take each mark back, as it is saved. */
    val undoMarks: Flow<() -> Unit>,
    /** Marks the part as finished, or as not finished. */
    val onMark: (isFinished: Boolean) -> Unit,
    override val close: () -> Unit,
) : RouteSession

typealias OpenPartDialog = (entryId: String) -> PartDialogSession

/** The production source: one [PartSheetViewModel] in a store of its own, cleared on close. */
fun graphPartDialog(koin: Koin): OpenPartDialog =
    { entryId ->
        val part = koin.get<PartSheetViewModel> { parametersOf(entryId) }
        val store = ViewModelStore().apply { put(PART_STORE_KEY, part) }
        PartDialogSession(
            state = part.uiState,
            undoMarks = part.marked.map { marked -> { part.undoMark(marked.undo) } },
            onMark = part::markFinished,
            close = store::clear,
        )
    }

private const val PART_STORE_KEY = "part"
