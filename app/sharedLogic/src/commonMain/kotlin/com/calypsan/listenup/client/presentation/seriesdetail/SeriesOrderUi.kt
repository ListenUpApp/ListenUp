package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters

/**
 * The series page's order switcher, and the book list the chosen order produces. The defaults are a page
 * nobody has made an order for, read in Series order.
 *
 * @property selected the order the page shows.
 * @property inheritedFrom the series above whose choice this page follows; null when the choice is the page's
 *   own, or nobody chose. It says who chose, not whose order it is: for that, see [SeriesOrderList.Numbered.fullOrderOn].
 * @property groups the user-made orders on offer: the page's own, then those of each series above it, nearest
 *   first. A series with none to offer has no group.
 * @property list the books as [selected] lists them.
 * @property justLooking set while the page shows [selected] without following it; null on every other page. Once set, a
 *   ready page that has it null has stopped looking. A page that is loading again says nothing either way.
 */
data class SeriesOrderUi(
    val selected: SeriesOrderChoiceUi = SeriesOrderChoiceUi.Series,
    val inheritedFrom: SeriesCrumb? = null,
    val groups: List<SeriesOrderGroupUi> = [],
    val list: SeriesOrderList = SeriesOrderList.Sections,
    val justLooking: JustLookingUi? = null,
) {
    /**
     * The one user-made order a switcher with room for a single one shows beside the built-in two: the order
     * showing, else the first on offer. Null when there are none.
     */
    val featured: SeriesOrderOptionUi?
        get() {
            val options = groups.flatMap { it.options }
            return options.firstOrNull { it.isSelected } ?: options.firstOrNull()
        }
}

/**
 * The page was opened to look at an order the reader doesn't follow on it: "Just looking. You follow Ultimate Read
 * Order here.", with Follow beside it. Follow is [SeriesDetailViewModel.chooseOrder] with [SeriesOrderUi.selected].
 *
 * @property followed the order they do follow here, their own choice or one from a series above. Null when nobody
 *   chose, and the note is just "Just looking."
 * @property followedName its name when someone made it; null for the built-in ones.
 * @property followedInheritedFrom the series above whose choice [followed] is, as [SeriesOrderUi.inheritedFrom] says it
 *   for the order showing. Null when the choice is the page's own, or nobody chose.
 */
data class JustLookingUi(
    val followed: SeriesOrderChoiceUi?,
    val followedName: String?,
    val followedInheritedFrom: SeriesCrumb? = null,
)

/** An order the reader can pick on a series page. */
sealed interface SeriesOrderChoiceUi {
    /** Each sub-series in turn, then the series' own books. */
    data object Series : SeriesOrderChoiceUi

    /** By release date. */
    data object Publication : SeriesOrderChoiceUi

    /** The order someone made with id [orderId]. */
    data class UserMade(
        val orderId: String,
    ) : SeriesOrderChoiceUi
}

/**
 * The orders made for one series — "Made for Mistborn", or "From Cosmere" when it is not [isOwn].
 *
 * @property isOwn true for the page's own series, false for one above it.
 */
data class SeriesOrderGroupUi(
    val seriesId: String,
    val seriesName: String,
    val isOwn: Boolean,
    val options: List<SeriesOrderOptionUi>,
)

/**
 * One user-made order on offer.
 *
 * @property makerName who made it; null until their profile has synced.
 * @property booksHere how many of its books are on this page — equal to [total] on the page it was made for.
 * @property total how many books the whole order has for this reader. One it holds twice, or in several parts, counts
 *   once.
 * @property isSelected whether the page shows it now.
 * @property canEdit whether the reader may change it, on the page it was made for: the "Edit" beside it is there only
 *   then. On the page of a sub-series, an order from above is edited on the series it was made for.
 */
data class SeriesOrderOptionUi(
    val orderId: String,
    val name: String,
    val makerName: String?,
    val booksHere: Int,
    val total: Int,
    val isSelected: Boolean,
    val canEdit: Boolean = false,
)

/** The series page's books, in the shape the chosen order lists them. */
sealed interface SeriesOrderList {
    /** Series order: the headings and books of [SeriesDetailUiState.Ready.bookSections]. */
    data object Sections : SeriesOrderList

    /** Publication order: every book on the page in one list, undated books last. */
    data class ByPublication(
        val rows: List<DatedBookRow>,
    ) : SeriesOrderList

    /**
     * A user-made order.
     *
     * @property name the order's name.
     * @property rows the order's entries on this page: books, parts of books and, on the page the order was made for,
     *   books from outside the series. They are numbered by their place in the whole order, so a sub-series' page may
     *   count 2, 3, 4, 8.
     * @property total how many entries the whole order has for this reader, for "4 of 12". A whole book it holds twice
     *   counts once.
     * @property totalBooks how many books that is: several parts of one book are one book.
     * @property fullOrderOn the series the order was made for, when that is not this page: "From Cosmere", "See
     *   the full order on Cosmere".
     * @property notInOrder the page's other books, in Series order, for a last group. Never hidden, only folded. A book
     *   the order has only some stories of is one of them; one it has all the stories of isn't.
     * @property isNotInOrderCollapsed whether that group is folded. It starts open when the order has no books here.
     */
    data class Numbered(
        val name: String,
        val rows: List<OrderedBookRow>,
        val total: Int,
        val fullOrderOn: SeriesCrumb?,
        val notInOrder: List<BookListItem>,
        val isNotInOrderCollapsed: Boolean,
        val totalBooks: Int = total,
    ) : SeriesOrderList {
        /** How many of the order's [totalBooks] are on this page. One with several [rows] counts once. */
        val booksHere: Int get() = rows.distinctBy { it.book.id }.size
    }
}

/** One row of Publication order. [year] is null for an undated book. */
data class DatedBookRow(
    val book: BookListItem,
    val year: Int?,
)

/**
 * One row of a user-made order: a book, or a part of one.
 *
 * @property entryId the row's identity. Key lists by this, not by the book: an order may hold a book twice, and any
 *   number of its parts.
 * @property number its place in the whole order.
 * @property book the book it is, or is a part of. Its cover is the row's either way.
 * @property place where the book sits among the series, for the line under its title. Of a book from outside the
 *   order's series, its place in its own first series, whose name is empty when it is in none.
 * @property part the part of [book] it stands for, or null for the whole book.
 * @property note the line under [title] when it isn't [place]: for a part, and for a book from outside the series.
 */
data class OrderedBookRow(
    val entryId: String,
    val number: Int,
    val book: BookListItem,
    val place: BookPlaceUi,
    val part: OrderedPartUi? = null,
    val note: EntryNote? = null,
) {
    /** What the row is called: the part's name, or the book's. */
    val title: String get() = part?.name ?: book.title
}

/**
 * A run of chapters of a book, as an entry of its own in an order.
 *
 * @property chapters the numbers of its chapters, "Ch 73–89"; null when they have none, or none that make a range.
 * @property hasLostChapters whether the book's chapters changed and an end of the part can't be found any more: "Chapters
 *   changed. Choose again", for whoever may edit the order. It still plays as it did.
 */
data class OrderedPartUi(
    val name: String,
    val chapters: ShownChapters?,
    val durationMs: Long,
    val hasLostChapters: Boolean,
)

/** Where the reader is with one entry of an order. An entry they haven't started has none. */
sealed interface EntryProgressUi {
    /** Heard to its end, or marked as finished. */
    data object Finished : EntryProgressUi

    /**
     * Partway through.
     *
     * @property percent the percent to print, of the entry and not of the book it is a part of.
     * @property fraction the same for drawing a bar, `0..1`.
     */
    data class InProgress(
        val percent: Int,
        val fraction: Float,
        val remainingMs: Long,
    ) : EntryProgressUi
}

/**
 * Where a book sits among the series — "Mistborn Era 1 · Book 2", or "Also in Cosmere".
 *
 * @property isAlsoIn true when the book sits directly in a series that also has sub-series, whose own books the
 *   page heads "Also in Cosmere".
 * @property sequence the book's number in [seriesName], formatted; null when unnumbered.
 */
data class BookPlaceUi(
    val seriesName: String,
    val isAlsoIn: Boolean,
    val sequence: String?,
)

/** The place in a user-made order that Continue resumes: "Ultimate Read Order · 8 of 28", of the whole order's [total]. */
data class ResumeOrderUi(
    val name: String,
    val number: Int,
    val total: Int,
)

/**
 * The "New reading order" dialog, while it is open. The name being typed is the screen's own.
 *
 * @property nameError why the last name given was refused; null once it is typed in again.
 * @property isCreating true while the order is being made. The dialog stays, its buttons off.
 */
data class NewOrderUi(
    val nameError: AppError? = null,
    val isCreating: Boolean = false,
)

/**
 * "2 new books in Cosmere aren't in this order", for the maker of the order the page shows.
 *
 * @property orderId the order whose editor "Add them" opens.
 * @property count how many books, one or more.
 */
data class NewBooksNudgeUi(
    val orderId: String,
    val seriesName: String,
    val count: Int,
)

/** The reader made the order [orderId] on [seriesId]: open its editor. */
data class OrderMade(
    val orderId: String,
    val seriesId: String,
)

/** One-shot events of the series page. */
sealed interface SeriesDetailEvent {
    /**
     * The reader picked [choice] for [seriesName], and it is saved: confirm it, and offer
     * [SeriesDetailViewModel.undoChoice] with [undo]. It replaces any confirmation still showing.
     *
     * @property orderName the order's name when someone made it; null for the built-in ones.
     * @property seriesId the series it was picked for, always the one open when the event arrives.
     * @property undo takes back this pick, and no other.
     */
    data class OrderFollowed(
        val choice: SeriesOrderChoiceUi,
        val orderName: String?,
        val seriesId: String,
        val seriesName: String,
        val undo: OrderUndoToken,
    ) : SeriesDetailEvent
}

/**
 * Names one pick of a reading order, for [SeriesDetailViewModel.undoChoice]. Opaque: hand back the one the
 * confirmation came with. A later pick, or another series opening, makes it worthless, and one that came with no
 * pick undoes nothing.
 */
class OrderUndoToken
