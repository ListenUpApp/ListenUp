@file:OptIn(ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.client.presentation.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.client.core.fallbackTo
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.HistoryDetail
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.ListeningHistory
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import com.calypsan.listenup.client.playback.JumpUndo
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.core.BookId
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * The listener's history by day: all of it, or one book's when [bookId] is set.
 *
 * While the library is still arriving on this device ([libraryArriving]) the screen stays Loading: what is here so
 * far would read as the whole history.
 *
 * @property bookId the one book to show, or null for every book.
 * @property openAt the day to open at, ISO-8601, or null for the top. A day without listening opens the nearest
 *   earlier one, which holds a sitting that ran past midnight into it; with none earlier, the nearest later.
 */
class ListeningHistoryViewModel internal constructor(
    private val bookId: String?,
    private val openAt: String?,
    private val repository: ListeningHistoryRepository,
    private val placeJump: PlaceJump,
    libraryArriving: Flow<Boolean> = flowOf(false),
) : ViewModel() {
    /** Bumped by [retry]. The fallback sits inside the run, so a failure ends that run and not the screen's flow. */
    private val observationRuns = MutableStateFlow(0)

    /** A span in the opened sitting. Following a span rather than a sitting keeps it open as late sync redraws them. */
    private val openedSpanId = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ListeningHistoryUiState> =
        observationRuns
            .flatMapLatest {
                libraryArriving.distinctUntilChanged().flatMapLatest { arriving ->
                    if (arriving) flowOf(ListeningHistoryUiState.Loading) else observeHistory()
                }
            }.stateIn(viewModelScope, WhileSubscribedForUi, ListeningHistoryUiState.Loading)

    private val eventChannel = Channel<ListeningHistoryEvent>(Channel.BUFFERED)

    /** What a jump did, once each. */
    val events: Flow<ListeningHistoryEvent> = eventChannel.receiveAsFlow()

    private fun observeHistory(): Flow<ListeningHistoryUiState> =
        combine(repository.observe(bookId), openedSpanId) { history, spanId -> history.toUiState(spanId) }
            .fallbackTo { e ->
                logger.error(e) { "Couldn't load the listening history" }
                ListeningHistoryUiState.Error
            }

    private fun ListeningHistory.toUiState(spanId: String?): ListeningHistoryUiState {
        if (days.isEmpty()) return ListeningHistoryUiState.Empty
        return ListeningHistoryUiState.Ready(
            today = today,
            timeZone = timeZone,
            days = days,
            totals = totals,
            openDay = openAt?.let { asked -> (days.firstOrNull { it.date <= asked } ?: days.last()).date },
            opened = spanId?.let(::detailOf),
        )
    }

    /** Try again after an error. A healthy history is already live and is left alone. */
    fun retry() {
        if (uiState.value is ListeningHistoryUiState.Error) observationRuns.update { it + 1 }
    }

    /** Open the sitting with this [key]. */
    fun open(key: String) {
        openedSpanId.value = key
    }

    /** Close the opened sitting. */
    fun close() {
        openedSpanId.value = null
    }

    /**
     * Play from [place]. With [askFirst], a jump that would lose the listener's place in that book does nothing but
     * announce [ListeningHistoryEvent.WouldLosePlace]; the answer is to call this again without it.
     *
     * A book that waits for review or has gone from the library is not played, however it was asked for.
     */
    fun playFrom(
        place: HistoryPlace,
        askFirst: Boolean,
    ) {
        if (!canPlay(place.bookId)) return
        if (!askFirst) return jumpTo(place)
        viewModelScope.launch {
            val lostMs = placeJump.placeLostBy(BookId(place.bookId), place.bookMs)
            if (lostMs == null) {
                jumpTo(place)
            } else {
                val lost = repository.placeIn(place.bookId, lostMs)
                eventChannel.trySend(ListeningHistoryEvent.WouldLosePlace(place, lost))
            }
        }
    }

    private fun canPlay(bookId: String): Boolean {
        val days = (uiState.value as? ListeningHistoryUiState.Ready)?.days.orEmpty()
        val sittings = days.asSequence().flatMap { it.sittings + it.brief }
        val book = sittings.map { it.book }.firstOrNull { it.bookId == bookId }
        return book is HistoryBook.InLibrary && !book.isHeld
    }

    private fun jumpTo(place: HistoryPlace) {
        val undo = placeJump.jump(BookId(place.bookId), place.bookMs)
        eventChannel.trySend(ListeningHistoryEvent.Jumped(place, undo))
    }
}

/** What the history screen shows. */
sealed interface ListeningHistoryUiState {
    /** Before the history is read, or while the library is still arriving. */
    data object Loading : ListeningHistoryUiState

    /** Nothing has been listened to yet. */
    data object Empty : ListeningHistoryUiState

    /** The history could not be read; [ListeningHistoryViewModel.retry] tries again. */
    data object Error : ListeningHistoryUiState

    /**
     * @property today the listener's date now, ISO-8601, for telling "Today" and "Yesterday" by.
     * @property timeZone the IANA id of the zone [days] are counted in, the listener's own choice or else the device's.
     *   Write every time on the screen in it: in the device's zone, a row under Tuesday could show a Wednesday time.
     * @property days the days with listening, newest first; never empty.
     * @property totals all of [days] added up.
     * @property openDay the date of the day in [days] the screen was asked to open at, or null for the top.
     * @property opened the sitting that is open, or null when none is.
     */
    data class Ready(
        val today: String,
        val timeZone: String,
        val days: List<HistoryDay>,
        val totals: ListeningTotals,
        val openDay: String?,
        val opened: HistoryDetail?,
    ) : ListeningHistoryUiState
}

/** What came of [ListeningHistoryViewModel.playFrom]. */
sealed interface ListeningHistoryEvent {
    /**
     * The player was sent to [place]. Say so only once [JumpUndo.awaitPlaying] has: the book may never play.
     * [undo] takes the jump back; offer it only if it [JumpUndo.canUndo], and until [JumpUndo.awaitSpent].
     * All of it works after the screen has closed.
     */
    data class Jumped(
        val place: HistoryPlace,
        val undo: JumpUndo,
    ) : ListeningHistoryEvent

    /** Nothing has moved yet: playing from [place] would overwrite [lost], the listener's place in that book. */
    data class WouldLosePlace(
        val place: HistoryPlace,
        val lost: HistoryPlace,
    ) : ListeningHistoryEvent
}
