package com.calypsan.listenup.client.presentation.readingorder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.PartMark
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.domain.readingorder.partNote
import com.calypsan.listenup.client.domain.readingorder.savedPlaceOf
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.goesOnAt
import com.calypsan.listenup.client.playback.toPlayingPart
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.toEntryProgress
import com.calypsan.listenup.client.presentation.seriesdetail.toUi
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The sheet of one part of a book in a reading order, which has no page of its own: what it is, how far the listener
 * is, and whether they have finished it. [PartStarterViewModel] plays it.
 *
 * @param entryId the part's entry.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PartSheetViewModel internal constructor(
    entryId: String,
    private val readingOrders: ReadingOrderRepository,
    private val books: BookRepository,
    private val positions: PlaybackPositionRepository,
    private val partsOnRecord: PartsOnRecord,
    private val availabilities: FeatureAvailabilities,
    private val errorBus: ErrorBus,
) : ViewModel() {
    private val id = ReadingOrderEntryId(entryId)

    /** What the sheet shows. */
    val uiState: StateFlow<PartSheetUiState> =
        readingOrders
            .observeParts(setOf(id))
            .map { it.firstOrNull() }
            .distinctUntilChanged()
            .flatMapLatest { part -> if (part == null) flowOf(PartSheetUiState.Gone) else observeSheet(part) }
            .stateIn(viewModelScope, WhileSubscribedForUi, PartSheetUiState.Loading)

    private val markedChannel = Channel<PartMarked>(Channel.BUFFERED)

    /** The part was marked, once each time. The sheet itself has changed by then; [undoMark] takes it back. */
    val marked: Flow<PartMarked> = markedChannel.receiveAsFlow()

    private fun observeSheet(part: ReadingOrderEntry.Part): Flow<PartSheetUiState> {
        val listening =
            combine(
                readingOrders.observePartProgress([part]),
                readingOrders.observeReadingStates([part.bookId]),
                positions.observe(part.bookId),
            ) { progress, books, place ->
                PartListening(
                    progress = progress[part.id] ?: PartProgress.NotStarted,
                    isBookFinished = books[part.bookId] is BookReadingState.Finished,
                    goesOn = goesOnAt(part, place) != null,
                )
            }
        return combine(
            flow = books.observeBookListItems([part.bookId.value]),
            flow2 = books.observeChapters(part.bookId.value),
            flow3 = listening,
            flow4 = availabilities.observe(ServerFeature.READING_ORDER_PARTS),
        ) { found, chapters, listening, marking ->
            val book = found.firstOrNull() ?: return@combine PartSheetUiState.Gone
            val row = part.toUi(chapters)
            PartSheetUiState.Ready(
                bookId = book.id.value,
                bookTitle = book.title,
                name = row.name,
                note = partNote(row.name, book.title),
                chapters = row.chapters,
                durationMs = row.durationMs,
                progress = listening.progress.toEntryProgress(row.durationMs),
                finishedAtMs = (listening.progress as? PartProgress.Finished)?.atMs,
                isFinishedWithBook = listening.progress is PartProgress.Finished && listening.isBookFinished,
                play = listening.play,
                marking = marking,
            )
        }
    }

    private suspend fun goesOnAt(
        part: ReadingOrderEntry.Part,
        place: PlaybackPosition?,
    ): Long? =
        partsOnRecord.goesOnAt(
            part = part.toPlayingPart(bookDurationMs = 0),
            saved = place?.run { savedPlaceOf(positionMs, effectiveLastPlayedAtMs, readingOrderEntryId) },
        )

    /**
     * Mark the part as finished, or as not finished. [marked] follows. Does nothing while the state says it can't be
     * marked.
     */
    fun markFinished(isFinished: Boolean) {
        if ((uiState.value as? PartSheetUiState.Ready)?.canMark != true) return
        viewModelScope.launch {
            val result = if (isFinished) readingOrders.markPartFinished(id) else readingOrders.markPartNotFinished(id)
            when (result) {
                is AppResult.Success -> markedChannel.trySend(PartMarked(isFinished, PartMarkToken(result.data)))
                is AppResult.Failure -> errorBus.emit(result.error)
            }
        }
    }

    /** Take the mark back that [token] was given for: what the listener had said before stands again. */
    fun undoMark(token: PartMarkToken) {
        viewModelScope.launch {
            val result = readingOrders.setPartMark(id, token.before)
            if (result is AppResult.Failure) errorBus.emit(result.error)
        }
    }
}

/** How the listener stands with a part. [goesOn] is whether picking it goes on from a place inside it. */
private data class PartListening(
    val progress: PartProgress,
    val isBookFinished: Boolean,
    val goesOn: Boolean,
) {
    val play: PartPlayOffer
        get() =
            when {
                progress is PartProgress.Finished && goesOn -> PartPlayOffer.ContinueOrStartOver
                progress is PartProgress.Finished -> PartPlayOffer.ListenAgain
                progress is PartProgress.InProgress -> PartPlayOffer.Continue
                else -> PartPlayOffer.Play
            }
}

/** What the sheet of a part shows. */
sealed interface PartSheetUiState {
    /** Before the part is read. */
    data object Loading : PartSheetUiState

    /** The part is in no order any more, or its book has left the library: close the sheet. */
    data object Gone : PartSheetUiState

    /**
     * The part.
     *
     * @property bookId its book, for "Open Winter Tales", which [bookTitle] names.
     * @property note where it is from, under its name.
     * @property chapters the chapters it runs over, or null when they have no numbers.
     * @property durationMs how long it is: "Not started · 5h 3m".
     * @property progress how far the listener is, or null when they haven't started it.
     * @property finishedAtMs when they finished it: "Finished · 23 Dec".
     * @property isFinishedWithBook the whole book is finished, and so every part of it: "Finished with Winter Tales".
     * @property play what the button that plays it says.
     * @property marking whether the connected server takes marks. While it doesn't, the row that marks can't be chosen,
     *   and it says why.
     */
    data class Ready(
        val bookId: String,
        val bookTitle: String,
        val name: String,
        val note: EntryNote,
        val chapters: ShownChapters?,
        val durationMs: Long,
        val progress: EntryProgressUi?,
        val finishedAtMs: Long?,
        val isFinishedWithBook: Boolean,
        val play: PartPlayOffer,
        val marking: FeatureAvailability,
    ) : PartSheetUiState {
        /** Whether it is finished: "Mark as not finished" then, else "Mark as finished". */
        val isFinished: Boolean get() = finishedAtMs != null

        /** Whether there is a row to mark it. A finished book is marked on its own page. */
        val offersMark: Boolean get() = !isFinishedWithBook

        /** Whether that row can be chosen. */
        val canMark: Boolean get() = offersMark && marking is FeatureAvailability.Available
    }
}

/** What the sheet of a part offers to play. */
enum class PartPlayOffer {
    /** It isn't started: "Play", [PartStarterViewModel.play]. */
    Play,

    /** It was left partway: "Continue", [PartStarterViewModel.play]. */
    Continue,

    /** It is finished: "Listen again", [PartStarterViewModel.play]. */
    ListenAgain,

    /**
     * It is finished, was started again and left partway: "Continue", [PartStarterViewModel.play], and beside it "Start
     * over", [PartStarterViewModel.startOver].
     */
    ContinueOrStartOver,
}

/** A part was marked as finished, or with [isFinished] false as not finished. [undo] is for [PartSheetViewModel.undoMark]. */
data class PartMarked(
    val isFinished: Boolean,
    val undo: PartMarkToken,
)

/** What the listener had said about a part before they marked it. Opaque: hand back the one [PartMarked] brought. */
@ConsistentCopyVisibility
data class PartMarkToken internal constructor(
    internal val before: PartMark,
)
