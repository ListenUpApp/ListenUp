package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onSuccess
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.repository.AddableBookSearch
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * What the editor of the order [id] puts into it: the books and parts chosen in the list of books to add, and the parts
 * made in the chapter chooser, which can be changed there too.
 *
 * @param write runs a change after those before it.
 * @param withRemoved adds the entries that can still be put back, each where its Undo would put it.
 */
internal class ReadingOrderAdditions(
    private val id: ReadingOrderId,
    private val orders: ReadingOrderRepository,
    contents: Flow<ReadingOrderContents>,
    books: BookRepository,
    search: AddableBookSearch,
    guestsSupport: Flow<FeatureAvailability>,
    private val errorBus: ErrorBus,
    private val write: (change: suspend () -> Unit) -> Unit,
    private val withRemoved: (List<ReadingOrderEntry>) -> List<ReadingOrderEntry>,
    private val onBooksAdded: (count: Int) -> Unit,
) {
    val picker =
        ReadingOrderBookPicker(
            contents = contents,
            books = books,
            search = search,
            guestsSupport = guestsSupport,
        )
    val chooser = PartChooser(contents, books)

    private val addedChannel = Channel<PartsAdded>(Channel.BUFFERED)

    /** Parts that were added, once each time. */
    val partsAdded: Flow<PartsAdded> = addedChannel.receiveAsFlow()

    /** The additions that can still be undone. */
    private val undoable = mutableMapOf<PartsAddedToken, AddedEntries>()

    /** What stands in the place of an entry that left: a book's stories, or the book again once they were undone. */
    private val successors = mutableMapOf<ReadingOrderEntryId, List<ReadingOrderEntryId>>()

    /** Adds what is chosen in the list of books at the end of the order, and starts the list afresh. */
    fun addSelected(contents: ReadingOrderContents.Open) {
        // Taken now, not when their turn to be written comes: closing the list meanwhile forgets the choice.
        val taken = picker.take(contents) ?: return
        write { if (taken.hasParts) addTogether(taken) else addBooks(taken) }
    }

    private suspend fun addBooks(taken: TakenBooks) {
        when (val result = orders.addBooks(id, taken.items.map { it.bookId })) {
            is AppResult.Success -> {
                onBooksAdded(result.data)
            }

            is AppResult.Failure -> {
                picker.putBack(taken)
                errorBus.emit(result.error)
            }
        }
    }

    /** Adds books and parts in the sequence the list has them. What can't be added is chosen again, with all after it. */
    private suspend fun addTogether(taken: TakenBooks) {
        var added = AddedEntries()
        for ([index, item] in taken.items.withIndex()) {
            when (val result = add(item)) {
                is AppResult.Success -> {
                    added += result.data
                }

                is AppResult.Failure -> {
                    picker.putBack(taken.copy(items = taken.items.drop(index)))
                    errorBus.emit(result.error)
                    break
                }
            }
        }
        if (added.names.isEmpty()) {
            if (added.ids.isNotEmpty()) onBooksAdded(added.ids.size)
        } else {
            offerUndo(added)
        }
    }

    private suspend fun add(item: TakenItem): AppResult<AddedEntries> =
        when (item) {
            is TakenItem.Parts -> {
                orders.addParts(id, item.parts).asAdded(item.parts)
            }

            is TakenItem.WholeBook -> {
                val before = entries().mapTo(HashSet()) { it.id }
                when (val result = orders.addBooks(id, [item.bookId])) {
                    is AppResult.Success -> {
                        val ids =
                            entries()
                                .filterIsInstance<ReadingOrderEntry.WholeBook>()
                                .filter { it.bookId == item.bookId && it.id !in before }
                                .map { it.id }
                        AppResult.Success(AddedEntries(ids))
                    }

                    is AppResult.Failure -> {
                        result
                    }
                }
            }
        }

    /** Does what the chooser was opened for with the parts in [choice], and closes it once that is saved. */
    fun finishChoosing(choice: PartChoice) {
        if (!choice.canFinish || !chooser.startSaving()) return
        when (val target = choice.target) {
            is PartTarget.ForList -> {
                picker.useParts(target.bookId, choice.parts)
                chooser.close()
            }

            is PartTarget.Behind -> {
                write { closeAfter(putPartsBehind(target, choice))?.let { offerUndo(it) } }
            }

            is PartTarget.Change -> {
                write { val _ = closeAfter(orders.changePart(id, target.part.id, choice.parts.single())) }
            }

            null -> {
                chooser.saveFailed()
            }
        }
    }

    /** Puts the parts of [choice] behind their whole book, or in its place. */
    private suspend fun putPartsBehind(
        book: PartTarget.Behind,
        choice: PartChoice,
    ): AppResult<AddedEntries> {
        val above = withRemoved(entries()).takeWhile { it.id != book.entryId }.reversed()
        return orders
            .splitBook(id = id, entryId = book.entryId, parts = choice.parts, keepsBook = !choice.bookLeaves)
            .asAdded(choice.parts, instead = ReplacedBook(book.bookId, above).takeIf { choice.bookLeaves })
            .onSuccess { if (choice.bookLeaves) successors[book.entryId] = it.ids }
    }

    private fun <T : Any> closeAfter(saved: AppResult<T>): T? =
        when (saved) {
            is AppResult.Success -> {
                chooser.close()
                saved.data
            }

            is AppResult.Failure -> {
                chooser.saveFailed()
                errorBus.emit(saved.error)
                null
            }
        }

    /**
     * Takes out again what [token] stands for. Works once. If it can't be saved, [partsAdded] comes again with the same
     * token, so that Undo is on offer again.
     */
    fun undo(token: PartsAddedToken) {
        val added = undoable.remove(token) ?: return
        write {
            val failure = takeOut(added)
            if (failure != null) {
                errorBus.emit(failure.error)
                offerUndo(added, token)
            }
        }
    }

    /** Takes [added] out, and puts the book back that it replaced. Answers what couldn't be saved, or null. */
    private suspend fun takeOut(added: AddedEntries): AppResult.Failure? {
        for (entryId in added.ids) {
            val result = orders.removeEntry(id, entryId)
            if (result is AppResult.Failure && result.error !is ReadingOrderError.NotFound) return result
        }
        val book = added.instead ?: return null
        val after = nearest(book.above, entries())?.id
        return when (val result = orders.restoreBook(id, book.bookId, after)) {
            is AppResult.Success -> {
                val restored = entries().filter { it is ReadingOrderEntry.WholeBook && it.bookId == book.bookId }
                added.ids.forEach { successors[it] = restored.map(ReadingOrderEntry::id) }
                null
            }

            is AppResult.Failure -> {
                result
            }
        }
    }

    /**
     * Which of [entries] something goes back behind that had [above] over it, the nearest first: the nearest that is
     * still there, or what stands in its place, or null when none is. A book that was itself put back since is known by
     * its book, its entry being new.
     */
    fun nearest(
        above: List<ReadingOrderEntry>,
        entries: List<ReadingOrderEntry>,
    ): ReadingOrderEntry? {
        val byId = entries.associateBy { it.id }
        return above.firstNotNullOfOrNull { wanted ->
            standingFor(wanted.id, byId)
                ?: entries.firstOrNull { entry ->
                    wanted is ReadingOrderEntry.WholeBook && entry is ReadingOrderEntry.WholeBook &&
                        entry.bookId == wanted.bookId
                }
        }
    }

    private fun standingFor(
        entryId: ReadingOrderEntryId,
        entries: Map<ReadingOrderEntryId, ReadingOrderEntry>,
    ): ReadingOrderEntry? =
        entries[entryId]
            ?: successors[entryId].orEmpty().asReversed().firstNotNullOfOrNull { standingFor(it, entries) }

    private fun offerUndo(
        added: AddedEntries,
        token: PartsAddedToken = PartsAddedToken(),
    ) {
        undoable[token] = added
        val _ =
            addedChannel.trySend(PartsAdded(added.names, bookCount = added.ids.size - added.names.size, undo = token))
    }

    private suspend fun entries(): List<ReadingOrderEntry> =
        orders
            .observeReadingOrders()
            .first()
            .orders
            .firstOrNull { it.id == id }
            ?.entries
            .orEmpty()
}

/** Entries that were added, the [names] of the parts among them, and the whole book they came [instead] of. */
private data class AddedEntries(
    val ids: List<ReadingOrderEntryId> = [],
    val names: List<String> = [],
    val instead: ReplacedBook? = null,
) {
    operator fun plus(other: AddedEntries) = AddedEntries(ids + other.ids, names + other.names)
}

/** A whole book that left the order, and the entries that were [above] it, the nearest first. */
private data class ReplacedBook(
    val bookId: BookId,
    val above: List<ReadingOrderEntry>,
)

private fun AppResult<List<ReadingOrderEntryId>>.asAdded(
    parts: List<ReadingOrderPart>,
    instead: ReplacedBook? = null,
): AppResult<AddedEntries> =
    when (this) {
        is AppResult.Success -> AppResult.Success(AddedEntries(data, parts.map { it.name }, instead))
        is AppResult.Failure -> this
    }

/** Something chosen in the list of books to add. */
internal sealed interface TakenItem {
    val bookId: BookId

    /** The whole book. */
    data class WholeBook(
        override val bookId: BookId,
    ) : TakenItem

    /** Parts of it, in the order they go in. */
    data class Parts(
        override val bookId: BookId,
        val parts: List<ReadingOrderPart>,
    ) : TakenItem
}
