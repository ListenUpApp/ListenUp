package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow

/** What the reading-order editor shows. */
sealed interface ReadingOrderEditorUiState {
    /** The order is being read. */
    data object Loading : ReadingOrderEditorUiState

    /**
     * There is nothing to edit: the order was deleted, here or elsewhere, or the reader may no longer change it.
     * The screen closes, as it does on [ReadingOrderEditorEvent.Finished].
     */
    data object Gone : ReadingOrderEditorUiState

    /**
     * The order, every change to which is saved as it is made.
     *
     * @property name the saved name. The text being typed is the screen's own; it starts from this, and again
     *   whenever this changes.
     * @property nameError why the last name given was refused; the saved [name] stays. Null once it is typed in again.
     * @property seriesName the series the order was made for.
     * @property hasSubSeries whether that series has sub-series, whose books the order can hold too. The note under
     *   the series' name says so only then.
     * @property rows its books in order, numbered from 1. Key them by entry id. A drag in progress is already in them.
     * @property liftedEntryId the row picked up by [ReadingOrderEditorViewModel.liftEntry], until it is put down.
     * @property isOnline false shows the "You're offline" note. Everything still saves.
     * @property deletion the "Delete this order?" dialog, while it is open.
     * @property editing whether the connected server takes books added, moved and removed. The name and deleting the
     *   order don't depend on it.
     */
    data class Ready(
        val name: String,
        val nameError: AppError?,
        val seriesName: String,
        val hasSubSeries: Boolean,
        val rows: List<OrderedBookRow>,
        val liftedEntryId: String?,
        val isOnline: Boolean,
        val deletion: OrderDeletionUi?,
        val editing: FeatureAvailability = FeatureAvailability.Available,
    ) : ReadingOrderEditorUiState
}

/**
 * The "Delete this order?" dialog.
 *
 * @property isDeleting true from the reader's yes until the order is gone. It can take a moment, because a sync in
 *   progress finishes first; the dialog stays, its buttons off.
 */
data class OrderDeletionUi(
    val followers: OrderFollowersUi,
    val isDeleting: Boolean,
)

/** Who follows the order being deleted. Each has one sentence of its own. */
sealed interface OrderFollowersUi {
    /**
     * Still asking the server, for two seconds at most; one of the others follows. A dialog that can change reads as
     * for [Unknown] meanwhile, and one that can't waits for the answer before it opens.
     */
    data object Counting : OrderFollowersUi

    /** The server didn't say: offline, slow, or too old to know. The dialog leaves the count out. */
    data object Unknown : OrderFollowersUi

    /** Nobody. */
    data object Nobody : OrderFollowersUi

    /** The reader, and nobody else. */
    data object OnlyYou : OrderFollowersUi

    /** One person, who isn't the reader. */
    data object OnePerson : OrderFollowersUi

    /** [count] people, two or more, the reader among them when [includesYou]. */
    data class People(
        val count: Int,
        val includesYou: Boolean,
    ) : OrderFollowersUi
}

/** What the list of books to add shows. */
sealed interface AddBooksUiState {
    /** Nothing to choose from yet. */
    data object Loading : AddBooksUiState

    /**
     * Every book of the order's series and its sub-series, grouped as the series page groups them.
     *
     * @property seriesName the series they come from: "Add books from Cosmere".
     * @property query the search text. A group with no match is left out, so [groups] is empty when nothing matches.
     * @property selectedCount how many are chosen, those the search hides included: "Add 3 books". The button is off
     *   at 0.
     */
    data class Ready(
        val seriesName: String,
        val query: String,
        val groups: List<AddBooksGroupUi>,
        val selectedCount: Int,
    ) : AddBooksUiState
}

/**
 * One heading of the list of books to add, and the books under it.
 *
 * @property key stable across updates, for list diffing.
 * @property path the names that head the group, outermost first: "Mistborn › Mistborn Era 1". Empty when the series
 *   has no sub-series: its one group needs no heading.
 * @property isAlsoIn true for the books that sit directly in a series with sub-series. The heading is then
 *   "Also in Cosmere", after the last name of [path].
 */
data class AddBooksGroupUi(
    val key: String,
    val path: List<String>,
    val isAlsoIn: Boolean,
    val books: List<AddableBookUi>,
)

/**
 * One book that could go in the order.
 *
 * @property sequence its number in the series it is listed under, formatted; null when unnumbered.
 * @property numberInOrder its place when it is in the order already: "Already in the order · 2". It can't be chosen.
 * @property isSelected chosen, so "will be added at the end".
 */
data class AddableBookUi(
    val book: BookListItem,
    val sequence: String?,
    val numberInOrder: Int?,
    val isSelected: Boolean,
) {
    /** Whether choosing it does anything. */
    val isSelectable: Boolean get() = numberInOrder == null
}

/** One-shot events of the reading-order editor. Positions count from 1. */
sealed interface ReadingOrderEditorEvent {
    /** The reader is done, by [ReadingOrderEditorViewModel.finish], and the name is saved: close the screen. */
    data object Finished : ReadingOrderEditorEvent

    /** A book moved, by a menu, a drop or a step of a lift: say "The Final Empire, position 2 of 12". */
    data class Moved(
        val title: String,
        val position: Int,
        val total: Int,
    ) : ReadingOrderEditorEvent

    /** A book was picked up: say "The Final Empire, lifted. Position 2 of 12." */
    data class Lifted(
        val title: String,
        val position: Int,
        val total: Int,
    ) : ReadingOrderEditorEvent

    /** The lifted book was put down where it is: say "The Final Empire, dropped. Position 2 of 12." */
    data class Dropped(
        val title: String,
        val position: Int,
        val total: Int,
    ) : ReadingOrderEditorEvent

    /** The lift was called off, and the book is back: say "The Final Empire, back at position 2 of 12." */
    data class LiftCancelled(
        val title: String,
        val position: Int,
        val total: Int,
    ) : ReadingOrderEditorEvent

    /**
     * A book was taken out: say so, and offer [ReadingOrderEditorViewModel.undoRemove] with [undo]. It comes again,
     * with the same [undo], when an Undo couldn't be saved.
     */
    data class Removed(
        val title: String,
        val undo: RemovedBookToken,
    ) : ReadingOrderEditorEvent

    /**
     * The chosen books are in: close the list if it covers the editor, and say how many. When [count] is 0, another
     * device put them in first: close the list and say nothing.
     */
    data class BooksAdded(
        val count: Int,
    ) : ReadingOrderEditorEvent

    /**
     * The order was deleted here. Only for saying so: [ReadingOrderEditorUiState.Gone] closes the screen, and may
     * get there first.
     */
    data class Deleted(
        val orderName: String,
    ) : ReadingOrderEditorEvent
}

/** Names one removed book, for [ReadingOrderEditorViewModel.undoRemove]. Opaque: hand back the one the event brought. */
class RemovedBookToken
