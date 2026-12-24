package com.calypsan.listenup.server.sync

import app.cash.sqldelight.TransactionWithReturn
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.sync.ReadingOrderBookSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderPartSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.services.PartMatching
import com.calypsan.listenup.server.services.StoredChapter
import kotlinx.coroutines.currentCoroutineContext

/** What an edit of one entry came to. Everything but [DONE] changed nothing. */
internal enum class EntryOutcome {
    /** The entry is as asked, by this edit or by the same one before it. */
    DONE,

    /** The order, or the entry an edit is about, isn't there, or went since the caller looked. */
    GONE,

    /** The entry id is already taken by an entry for another order or book, or of the other kind. */
    ID_TAKEN,

    /** The whole book already has a live entry in the order under another id. */
    ALREADY_IN_ORDER,

    /** The book doesn't have those chapters in that order, or the part is of another book. */
    NO_SUCH_CHAPTERS,
}

/**
 * One open transaction that edits an order's entries, or the marks on them, and how to announce what it writes.
 *
 * @property transaction the transaction.
 * @property isSuppressed whether the caller silenced the firehose ([FirehoseSuppressed]).
 * @property capture where the caller collects its own frames, if it does.
 */
internal data class EntryEdit(
    val transaction: TransactionWithReturn<*>,
    val isSuppressed: Boolean,
    val capture: FrameCapture?,
)

/**
 * The entries of a reading order: its whole books ([books]) and its parts of books ([parts]), two tables with one
 * sequence of positions. Whatever adds, moves or removes an entry goes through here, so neither table can be forgotten.
 *
 * Every edit is one transaction that holds the write lock before it reads. So two adds can't take the same place, in
 * one table or across the two, and none can land on an order that was just deleted. The order's own row moves with its
 * entries, in the same transaction: its `updatedAt` tells every device when the order was last changed. An edit that
 * changes nothing leaves it alone.
 */
internal class ReadingOrderEntries(
    private val db: ListenUpDatabase,
    private val orders: ReadingOrderRepository,
    private val books: ReadingOrderBookRepository,
    private val parts: ReadingOrderPartRepository,
    private val marks: ReadingOrderPartMarkRepository,
) {
    /**
     * Appends the whole book [bookId] to [orderId] as [entryId]. The same entry again, live or removed, is a replay:
     * nothing changes, and a removed entry stays removed.
     */
    suspend fun appendBook(
        orderId: String,
        entryId: ReadingOrderEntryId,
        bookId: BookId,
    ): EntryOutcome =
        editing(orderId, gone = EntryOutcome.GONE) {
            earlierAdd(orderId = orderId, entryId = entryId.value, bookId = bookId.value, isPart = false)?.let {
                return@editing it
            }
            if (db.readingOrderBooksQueries.existsLiveForOrderAndBook(orderId, bookId.value).executeAsOne()) {
                return@editing EntryOutcome.ALREADY_IN_ORDER
            }
            books.store(
                ReadingOrderBookSyncPayload(
                    id = entryId.value,
                    readingOrderId = orderId,
                    bookId = bookId.value,
                    position = nextPosition(orderId),
                    revision = 0,
                    updatedAt = 0,
                    createdAt = 0,
                ),
                edit = this,
            )
            touch(orderId)
            EntryOutcome.DONE
        }

    /** Appends [part] to [orderId] as [entryId]; a replay as in [appendBook]. Parts may overlap and repeat. */
    suspend fun appendPart(
        orderId: String,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): EntryOutcome =
        editing(orderId, gone = EntryOutcome.GONE) {
            earlierAdd(orderId = orderId, entryId = entryId.value, bookId = part.bookId.value, isPart = true)
                ?.let { return@editing it }
            val ends =
                chaptersOf(part.bookId.value).exactly(part.first, part.last)
                    ?: return@editing EntryOutcome.NO_SUCH_CHAPTERS
            parts.store(
                ReadingOrderPartSyncPayload(
                    id = entryId.value,
                    readingOrderId = orderId,
                    bookId = part.bookId.value,
                    position = nextPosition(orderId),
                    name = part.name,
                    first = ends.first,
                    last = ends.last,
                    endMs = ends.endMs,
                    revision = 0,
                    updatedAt = 0,
                    createdAt = 0,
                ),
                edit = this,
            )
            touch(orderId)
            EntryOutcome.DONE
        }

    /**
     * Gives the live part [entryId] the name and chapters of [part]. Everyone's marks on it go when the old and new
     * chapters have nothing in common, because it is another story then. They stay when the old ones were lost:
     * whoever chooses again is putting the same story right, and where it used to be says nothing.
     *
     * Chapters sent just as the part has them aren't looked up, so a part whose chapters are lost can be renamed.
     */
    suspend fun changePart(
        orderId: String,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): EntryOutcome =
        editing(orderId, gone = EntryOutcome.GONE) {
            val old =
                parts.find(entryId.value)?.takeIf { it.readingOrderId == orderId && it.deletedAt == null }
                    ?: return@editing EntryOutcome.GONE
            if (old.bookId != part.bookId.value) return@editing EntryOutcome.NO_SUCH_CHAPTERS
            val new =
                if (part.first == old.first && part.last == old.last) {
                    old.copy(name = part.name)
                } else {
                    val ends =
                        chaptersOf(old.bookId).exactly(part.first, part.last)
                            ?: return@editing EntryOutcome.NO_SUCH_CHAPTERS
                    old.at(ends).copy(name = part.name)
                }
            if (new != old) {
                parts.store(new, edit = this)
                if (!old.chaptersLost && !old.overlaps(new)) marks.clearFor(old.id, edit = this)
                touch(orderId)
            }
            EntryOutcome.DONE
        }

    /**
     * Puts the removed part [entryId] back at the end of [orderId], with its chapters found again among the ones the
     * book has now: nobody looked for them while it was out.
     */
    suspend fun restorePart(
        orderId: String,
        entryId: ReadingOrderEntryId,
    ): EntryOutcome =
        editing(orderId, gone = EntryOutcome.GONE) {
            val part =
                parts.find(entryId.value)?.takeIf { it.readingOrderId == orderId }
                    ?: return@editing EntryOutcome.GONE
            if (part.deletedAt != null) {
                val position = nextPosition(orderId)
                parts.store(part.matchedAgain(chaptersOf(part.bookId)).copy(position = position), edit = this)
                touch(orderId)
            }
            EntryOutcome.DONE
        }

    /**
     * Removes the entry [entryId], a whole book or a part, from [orderId]. One that isn't live there, whether unknown,
     * already removed or another order's, is already where the caller wants it.
     */
    suspend fun remove(
        orderId: String,
        entryId: ReadingOrderEntryId,
    ) {
        editing(orderId, gone = Unit) {
            val entry = live(orderId).find { it.id == entryId.value } ?: return@editing
            entry.remove(edit = this)
            touch(orderId)
        }
    }

    /**
     * Rearranges [orderId]'s live entries, of both kinds, into [arrangement] (a function of the current entry ids,
     * first to last, returning their new sequence), and rewrites only the rows whose position changes.
     *
     * The same entries in the same order may still be renumbered over a gap. Nobody can see that, so it doesn't count
     * as a change of the order.
     */
    suspend fun rearrange(
        orderId: String,
        arrangement: (List<String>) -> List<String>,
    ) {
        editing(orderId, gone = Unit) {
            val entries = live(orderId)
            val byId = entries.associateBy { it.id }
            val current = entries.map { it.id }
            val rearranged = arrangement(current)
            rearranged.forEachIndexed { position, id ->
                val entry = byId[id] ?: return@forEachIndexed
                if (entry.position != position) entry.move(position, edit = this)
            }
            if (rearranged != current) touch(orderId)
        }
    }

    /**
     * Removes every entry of [orderId] as part of [edit], the caller's own transaction: the entries' half of deleting
     * the order, which has to commit together with the order's own tombstone.
     */
    fun removeAll(
        orderId: String,
        edit: EntryEdit,
    ) {
        books.lockForWriting()
        live(orderId).forEach { it.remove(edit) }
    }

    /** Runs [edit] in one transaction that holds the write lock, or returns [gone] when [orderId] isn't live. */
    private suspend fun <R> editing(
        orderId: String,
        gone: R,
        edit: EntryEdit.() -> R,
    ): R {
        val isSuppressed = currentCoroutineContext()[FirehoseSuppressed.Key] != null
        val capture = currentCoroutineContext()[FrameCapture.Key]
        return suspendTransaction(db) {
            books.lockForWriting()
            if (db.readingOrdersQueries.isLive(orderId).executeAsOne()) {
                EntryEdit(this, isSuppressed, capture).edit()
            } else {
                gone
            }
        }
    }

    /** What an add comes to when its id is already used, live or removed: a replay, or a clash. Null when it is new. */
    private fun earlierAdd(
        orderId: String,
        entryId: String,
        bookId: String,
        isPart: Boolean,
    ): EntryOutcome? {
        val book = db.readingOrderBooksQueries.selectById(entryId).executeAsOneOrNull()
        val part = parts.find(entryId)
        if (book == null && part == null) return null
        val isReplay =
            if (isPart) {
                part?.readingOrderId == orderId && part.bookId == bookId
            } else {
                book?.reading_order_id == orderId && book.book_id == bookId
            }
        return if (isReplay) EntryOutcome.DONE else EntryOutcome.ID_TAKEN
    }

    private fun live(orderId: String): List<LiveEntry> =
        db.readingOrderEntriesQueries
            .selectLive(orderId) { id, position, isPart -> LiveEntry(id, position.toInt(), isPart = isPart != 0L) }
            .executeAsList()

    /** One past the last live entry of either kind. */
    private fun nextPosition(orderId: String): Int = live(orderId).lastOrNull()?.let { it.position + 1 } ?: 0

    private fun LiveEntry.move(
        position: Int,
        edit: EntryEdit,
    ) {
        if (isPart) parts.move(id, position, edit) else books.move(id, position, edit)
    }

    private fun LiveEntry.remove(edit: EntryEdit) {
        if (isPart) parts.remove(id, edit) else books.remove(id, edit)
    }

    private fun EntryEdit.touch(orderId: String) {
        with(orders) { transaction.touchOrder(ReadingOrderId(orderId), isSuppressed, capture) }
    }

    /** The chapters [bookId] has now, read in the open transaction, so a rescan can't replace them meanwhile. */
    private fun chaptersOf(bookId: String): PartMatching =
        PartMatching.of(
            chapters =
                db.bookChaptersQueries
                    .selectByBookIds([bookId])
                    .executeAsList()
                    .map { StoredChapter(it.title, it.start_time, it.duration) },
            bookDurationMs = db.booksQueries.durationForBook(bookId).executeAsOneOrNull() ?: 0,
        )

    /** A live entry of either kind. */
    private data class LiveEntry(
        val id: String,
        val position: Int,
        val isPart: Boolean,
    )
}

private fun ReadingOrderPartSyncPayload.overlaps(other: ReadingOrderPartSyncPayload): Boolean =
    first.startMs < other.endMs && other.first.startMs < endMs
