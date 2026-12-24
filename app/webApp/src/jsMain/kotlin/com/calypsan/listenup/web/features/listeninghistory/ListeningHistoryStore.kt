package com.calypsan.listenup.web.features.listeninghistory

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.playback.JumpUndo
import com.calypsan.listenup.client.presentation.history.BookListeningViewModel
import com.calypsan.listenup.client.presentation.history.ListeningHistoryEvent
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.client.presentation.history.ListeningHistoryViewModel
import com.calypsan.listenup.web.nav.RouteSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapNotNull
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf

/**
 * Playback was sent to [place]; [awaitPlaying] waits until it plays from there, and answers false when it never does.
 * [undo] takes the jump back, even after the page that asked has closed; offer it only if by then it [canUndo],
 * and until [awaitSpent] answers. The listener closing the offer is [letGo].
 */
class HistoryJump(
    val place: HistoryPlace,
    val awaitPlaying: suspend () -> Boolean,
    val canUndo: () -> Boolean,
    val awaitSpent: suspend () -> Unit,
    val letGo: () -> Unit,
    val undo: () -> Unit,
)

/** An open history: every book's or one book's, with the sitting the reader has open. */
class ListeningHistorySession(
    val state: StateFlow<ListeningHistoryUiState>,
    /** Every jump [onPlayFrom] made, once each. */
    val jumps: Flow<HistoryJump>,
    /** Reads the history again after it failed. */
    val onRetry: () -> Unit,
    /** Opens the sitting with this key. */
    val onOpenSitting: (String) -> Unit,
    val onCloseSitting: () -> Unit,
    /** Plays from a place. Call it straight from the press: a browser only starts audio for one. */
    val onPlayFrom: (HistoryPlace) -> Unit,
    override val close: () -> Unit,
) : RouteSession

/** How a page gets its history: `bookId` null for every book, `day` null for the top. */
typealias OpenListeningHistory = (bookId: String?, day: String?) -> ListeningHistorySession

/** The production source: one [ListeningHistoryViewModel] in a store of its own, cleared on close. */
fun graphListeningHistory(koin: Koin): OpenListeningHistory =
    { bookId, day ->
        val history = koin.get<ListeningHistoryViewModel> { parametersOf(bookId, day) }
        val store = ViewModelStore().apply { put(LISTENING_HISTORY_STORE_KEY, history) }
        ListeningHistorySession(
            state = history.uiState,
            jumps = history.events.mapNotNull(::jumpOf),
            onRetry = history::retry,
            onOpenSitting = history::open,
            onCloseSitting = history::close,
            // Never asks first: the toast's Undo is the way back to the place the listener had.
            onPlayFrom = { place -> history.playFrom(place, askFirst = false) },
            close = store::clear,
        )
    }

private fun jumpOf(event: ListeningHistoryEvent): HistoryJump? =
    when (event) {
        is ListeningHistoryEvent.Jumped -> jumpTo(event.place, event.undo)

        // Only an asking jump announces this, and none here asks.
        is ListeningHistoryEvent.WouldLosePlace -> null
    }

private fun jumpTo(
    place: HistoryPlace,
    undo: JumpUndo,
) = HistoryJump(
    place = place,
    awaitPlaying = { undo.awaitPlaying() },
    canUndo = { undo.canUndo() },
    awaitSpent = { undo.awaitSpent() },
    letGo = { undo.letGo() },
    undo = { undo.undo() },
)

/** What one book's page says of the listener's time with it. */
class BookListeningSession(
    /** Null for no row: never listened to, or not known yet. */
    val totals: StateFlow<ListeningTotals?>,
    override val close: () -> Unit,
) : RouteSession

typealias OpenBookListening = (bookId: String) -> BookListeningSession

/** The production source: one [BookListeningViewModel] in a store of its own, cleared on close. */
fun graphBookListening(koin: Koin): OpenBookListening =
    { bookId ->
        val listening = koin.get<BookListeningViewModel> { parametersOf(bookId) }
        val store = ViewModelStore().apply { put(BOOK_LISTENING_STORE_KEY, listening) }
        BookListeningSession(totals = listening.totals, close = store::clear)
    }

private const val LISTENING_HISTORY_STORE_KEY = "listening-history"
private const val BOOK_LISTENING_STORE_KEY = "book-listening"
