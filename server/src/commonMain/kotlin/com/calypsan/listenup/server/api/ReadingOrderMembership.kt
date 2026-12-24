package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import com.calypsan.listenup.domain.readingorder.ReadingOrderPartName
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.sync.EntryOutcome
import com.calypsan.listenup.server.sync.ReadingOrderEntries
import com.calypsan.listenup.server.sync.ReadingOrderPartRepository

/** Most entry ids one reorder may name — a bound on the RPC frame. */
internal const val MAX_ENTRIES_PER_READING_ORDER_REORDER = 5_000

/**
 * The entries half of [ReadingOrderServiceImpl] (#962): adding whole books and parts of books, changing and restoring
 * parts, idempotent removes and the tolerant reorder, each addressing an entry by its own [ReadingOrderEntryId].
 * Callers have already passed the edit gate, so nothing here checks who may edit.
 *
 * Any book the caller can see may be in the order, from its series or not. One they can't see is NotFound, so that its
 * existence never leaks.
 */
internal class ReadingOrderMembership(
    private val entries: ReadingOrderEntries,
    private val parts: ReadingOrderPartRepository,
    private val accessPolicy: BookAccessPolicy,
) {
    /**
     * Appends the whole book [bookId] to [order] as the entry [entryId]. Replaying the same entry, live or removed,
     * changes nothing; an [entryId] taken by any other entry is `InvalidInput`; a book already live in the order under
     * another entry is `AlreadyInOrder` — a Success there would leave the caller's optimistic entry under an id the
     * server never stores. A removed book comes back as a new entry, at the end. An order deleted since [order] was
     * read is NotFound.
     */
    suspend fun add(
        order: ReadingOrderSyncPayload,
        caller: UserPrincipal,
        bookId: BookId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> {
        if (!caller.canSee(bookId.value)) return notFound("book=${bookId.value}")
        return entries.appendBook(order.id, entryId, bookId).toResult(order, entryId)
    }

    /** Appends [part] to [order] as the entry [entryId]. As [add], but a part never clashes with another entry's book. */
    suspend fun addPart(
        order: ReadingOrderSyncPayload,
        caller: UserPrincipal,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> =
        withValidName(caller, part) { entries.appendPart(order.id, entryId, it).toResult(order, entryId) }

    /** Gives the part [entryId] of [order] the name and chapters of [part]. */
    suspend fun changePart(
        order: ReadingOrderSyncPayload,
        caller: UserPrincipal,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> =
        withValidName(caller, part) { entries.changePart(order.id, entryId, it).toResult(order, entryId) }

    /** Puts the removed part [entryId] back at the end of [order]. */
    suspend fun restorePart(
        order: ReadingOrderSyncPayload,
        caller: UserPrincipal,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> {
        val bookId = parts.findAny(entryId)?.bookId
        if (bookId == null || !caller.canSee(bookId)) return notFound("entry=${entryId.value}")
        return entries.restorePart(order.id, entryId).toResult(order, entryId)
    }

    /**
     * Takes the entry [entryId] out of [order]. An entry that isn't live in this order — unknown, already
     * removed, or another order's — is already where the caller wants it.
     */
    suspend fun remove(
        order: ReadingOrderSyncPayload,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> {
        entries.remove(order.id, entryId)
        return AppResult.Success(Unit)
    }

    /**
     * Rearranges [order]'s entries by [ReadingOrderArrangement]; only rows whose position changes are rewritten.
     */
    suspend fun reorder(
        order: ReadingOrderSyncPayload,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> {
        if (orderedEntryIds.size > MAX_ENTRIES_PER_READING_ORDER_REORDER) {
            return AppResult.Failure(
                ReadingOrderError.InvalidInput(debugInfo = "reorder of ${orderedEntryIds.size} ids"),
            )
        }
        val requested = orderedEntryIds.map { it.value }
        entries.rearrange(order.id) { current -> ReadingOrderArrangement.arrange(current, requested) }
        return AppResult.Success(Unit)
    }

    private suspend fun UserPrincipal.canSee(bookId: String): Boolean =
        accessPolicy.canAccess(userId.value, role, bookId)

    /** Runs [write] with [part] under its valid name, unless [caller] can't see its book or the name isn't valid. */
    private suspend fun withValidName(
        caller: UserPrincipal,
        part: ReadingOrderPart,
        write: suspend (ReadingOrderPart) -> AppResult<Unit>,
    ): AppResult<Unit> {
        if (!caller.canSee(part.bookId.value)) return notFound("book=${part.bookId.value}")
        val name =
            ReadingOrderPartName.validate(part.name)
                ?: return AppResult.Failure(ReadingOrderError.InvalidInput(debugInfo = "part name"))
        return write(part.copy(name = name))
    }

    private fun EntryOutcome.toResult(
        order: ReadingOrderSyncPayload,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> {
        val entry = "entry=${entryId.value} order=${order.id}"
        return when (this) {
            EntryOutcome.DONE -> {
                AppResult.Success(Unit)
            }

            EntryOutcome.GONE -> {
                notFound(entry)
            }

            EntryOutcome.ALREADY_IN_ORDER -> {
                AppResult.Failure(ReadingOrderError.AlreadyInOrder(debugInfo = entry))
            }

            EntryOutcome.ID_TAKEN -> {
                AppResult.Failure(ReadingOrderError.InvalidInput(debugInfo = "$entry names another entry"))
            }

            EntryOutcome.NO_SUCH_CHAPTERS -> {
                AppResult.Failure(ReadingOrderError.InvalidInput(debugInfo = "$entry: the book has no such chapters"))
            }
        }
    }

    private fun notFound(debugInfo: String): AppResult.Failure =
        AppResult.Failure(ReadingOrderError.NotFound(debugInfo = debugInfo))
}
