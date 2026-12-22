package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [ReadingOrderRepository]: [choose] changes [readingOrders] as Room would, unless [chooseResult] fails,
 * and the edits do too, unless [editFailure] is set.
 */
internal class FakeReadingOrderRepository(
    val readingOrders: MutableStateFlow<ReadingOrders> = MutableStateFlow(ReadingOrders()),
    var chooseResult: AppResult<Unit> = AppResult.Success(Unit),
) : ReadingOrderRepository {
    /** Runs inside every [choose], before it takes effect. */
    var beforeChoosing: suspend () -> Unit = {}

    /** One entry per [choose] call, in order. */
    val chosen = mutableListOf<Pair<SeriesId, ReadingOrderChoice?>>()

    /** What [observeReadingStates] answers, by book. */
    val readingStates = MutableStateFlow<Map<BookId, BookReadingState>>(emptyMap())

    override fun observeReadingOrders(): Flow<ReadingOrders> = readingOrders

    override fun observeChoices(): Flow<Map<SeriesId, ReadingOrderChoice>> = readingOrders.map { it.choices }

    override fun observeReadingStates(bookIds: Set<BookId>): Flow<Map<BookId, BookReadingState>> =
        readingStates.map { states -> states.filterKeys { it in bookIds } }.distinctUntilChanged()

    override suspend fun choose(
        seriesId: SeriesId,
        choice: ReadingOrderChoice?,
    ): AppResult<Unit> {
        chosen += seriesId to choice
        beforeChoosing()
        if (chooseResult is AppResult.Success) {
            readingOrders.update { current ->
                current.copy(
                    choices =
                        if (choice ==
                            null
                        ) {
                            current.choices - seriesId
                        } else {
                            current.choices + (seriesId to choice)
                        },
                )
            }
        }
        return chooseResult
    }

    /** Runs inside every [create], before it takes effect. */
    var beforeCreating: suspend () -> Unit = {}

    /** When set, every edit fails with it and changes nothing. */
    var editFailure: AppError? = null

    /** What [followerCount] answers. */
    var followers: Int? = null

    /** Books an order names that this device doesn't have, which [restoreBook] leaves beside what they follow. */
    var notOnDevice: Set<BookId> = emptySet()

    /** Runs inside every [followerCount], before it answers. */
    var beforeCounting: suspend () -> Unit = {}

    private var nextId = 1

    override suspend fun create(
        seriesId: SeriesId,
        name: String,
    ): AppResult<ReadingOrderId> {
        beforeCreating()
        return edit {
            val id = ReadingOrderId("order-${nextId++}")
            val made =
                ReadingOrder(
                    id = id,
                    seriesId = seriesId,
                    name = name.trim(),
                    createdBy = MAKER_ID,
                    makerName = null,
                    lastChangedAt = 0,
                    entries = [],
                )
            readingOrders.update { it.copy(orders = it.orders + made) }
            id
        }
    }

    override suspend fun rename(
        id: ReadingOrderId,
        name: String,
    ): AppResult<Unit> = edit { change(id) { it.copy(name = name.trim()) } }

    override suspend fun delete(id: ReadingOrderId): AppResult<Unit> =
        edit {
            readingOrders.update { current ->
                current.copy(
                    orders = current.orders.filterNot { it.id == id },
                    choices = current.choices.filterValues { it.readingOrderIdOrNull() != id },
                )
            }
        }

    override suspend fun addBooks(
        id: ReadingOrderId,
        bookIds: List<BookId>,
    ): AppResult<Int> =
        edit {
            val present =
                readingOrders.value.orders
                    .first { it.id == id }
                    .entries
                    .map { it.bookId }
            val added =
                (bookIds.distinct() - present).map { ReadingOrderEntry(ReadingOrderEntryId("entry-${nextId++}"), it) }
            change(id) { it.copy(entries = it.entries + added) }
            added.size
        }

    override suspend fun removeEntry(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> =
        edit { change(id) { order -> order.copy(entries = order.entries.filterNot { it.id == entryId }) } }

    override suspend fun reorder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> =
        edit {
            change(id) { order -> order.copy(entries = order.entries.arrangedBy(orderedEntryIds)) }
        }

    override suspend fun restoreBook(
        id: ReadingOrderId,
        bookId: BookId,
        after: ReadingOrderEntryId?,
    ): AppResult<Unit> =
        edit {
            change(id) { order ->
                if (order.entries.any { it.bookId == bookId }) return@change order
                val seen = order.entries.filter { it.bookId !in notOnDevice || it.id == after }.map { it.id }
                val found = seen.indexOf(after)
                val index = if (after != null && found < 0) seen.size else found + 1
                val restored = ReadingOrderEntry(ReadingOrderEntryId("entry-${nextId++}"), bookId)
                val requested = seen.take(index) + restored.id + seen.drop(index)
                order.copy(entries = (order.entries + restored).arrangedBy(requested))
            }
        }

    override suspend fun followerCount(id: ReadingOrderId): Int? {
        beforeCounting()
        return followers
    }

    /** The rule the real repository and the server rearrange by. */
    private fun List<ReadingOrderEntry>.arrangedBy(requested: List<ReadingOrderEntryId>): List<ReadingOrderEntry> {
        val byId = associateBy { it.id.value }
        return ReadingOrderArrangement.arrange(byId.keys.toList(), requested.map { it.value }).map(byId::getValue)
    }

    private fun <T> edit(block: () -> T): AppResult<T> =
        editFailure?.let { AppResult.Failure(it) } ?: AppResult.Success(block())

    private fun change(
        id: ReadingOrderId,
        transform: (ReadingOrder) -> ReadingOrder,
    ) = readingOrders.update { current ->
        current.copy(orders = current.orders.map { if (it.id == id) transform(it) else it })
    }

    companion object {
        /** The maker of every order [create] makes. */
        const val MAKER_ID = "u1"
    }
}
