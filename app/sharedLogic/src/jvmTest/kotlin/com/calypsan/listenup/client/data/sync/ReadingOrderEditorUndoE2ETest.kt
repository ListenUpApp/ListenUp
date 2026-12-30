package com.calypsan.listenup.client.data.sync

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.repository.unsyncedBook
import com.calypsan.listenup.client.data.sync.testing.ClientEngineScope
import com.calypsan.listenup.client.data.sync.testing.withClientSyncEngineAgainstServer
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.model.SeriesLineage
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorViewModel
import com.calypsan.listenup.client.presentation.seriesdetail.book
import com.calypsan.listenup.client.presentation.seriesdetail.reader
import com.calypsan.listenup.client.test.fake.FakeAddableBookSearch
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.client.test.fake.FakeNetworkMonitor
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private val BOOKS: List<String> = ["a", "held", "x", "y", "b"]

/** The editor's Undo over the real repository, Room and outbox, drained to a real server in the same process. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingOrderEditorUndoE2ETest :
    FunSpec({
        beforeTest { Dispatchers.setMain(Dispatchers.Default.limitedParallelism(1)) }
        afterTest { Dispatchers.resetMain() }

        test("two neighbours removed and put back, in either order, return beside a book the editor doesn't list") {
            withClientSyncEngineAgainstServer {
                val id = seedOrder()
                val editor = editorOf(id)
                val store = ViewModelStore().apply { put("editor", editor) }
                withContext(Dispatchers.Main) {
                    val watching = launch { editor.state.collect { } }
                    for (removals in [["x", "y"], ["y", "x"]]) {
                        for (undone in [["x", "y"], ["y", "x"]]) {
                            withClue("removed $removals, undone $undone") {
                                editor.awaitRows(4)
                                val tokens = removals.associateWith { editor.remove(it) }
                                undone.forEach { editor.undoRemove(tokens.getValue(it)) }
                                awaitEntries(id, BOOKS.size)

                                localBooks(id) shouldContainExactly BOOKS
                                drainAll()
                                serverReadingOrderBookRepository.liveMembers(id.value).map { it.bookId } shouldContainExactly
                                    BOOKS
                            }
                        }
                    }
                    watching.cancel()
                }
                store.clear()
            }
        }
    })

/** An order of [BOOKS], on this device and the server. */
private suspend fun ClientEngineScope.seedOrder(): ReadingOrderId {
    val cosmere = serverSeriesRepository.resolveOrCreate("Cosmere")
    BOOKS.forEach { id ->
        serverBookRepository.upsert(bookIn(cosmere, id)).shouldBeInstanceOf<AppResult.Success<*>>()
        clientDatabase.bookDao().upsert(unsyncedBook(id))
    }
    val id = readingOrderRepository.create(cosmere, "Mine").value()
    val _ = readingOrderRepository.addBooks(id, BOOKS.map(::BookId)).value()
    drainAll()
    return id
}

private suspend fun ClientEngineScope.editorOf(id: ReadingOrderId): ReadingOrderEditorViewModel {
    val seriesId = order(id).seriesId
    return ReadingOrderEditorViewModel(
        orderId = id.value,
        readingOrderRepository = readingOrderRepository,
        bookRepository = FakeBookRepository((BOOKS - "held").map { book(it, seriesId.value, sequence = null, year = null) }),
        addableBooks = FakeAddableBookSearch(),
        seriesRepository = flatSeries(seriesId),
        userRepository = FakeUserRepository().apply { currentUser.value = reader("u1") },
        permissionsRepository = FakePermissionsRepository(Permission.MAKE_READING_ORDERS),
        networkMonitor = FakeNetworkMonitor(),
        availabilities = FakeFeatureAvailabilities(),
        errorBus = ErrorBus(),
    )
}

/** One series of [BOOKS]. "held" is on the device but not in the hierarchy, as a book held for review is. */
private fun flatSeries(id: SeriesId): SeriesRepository {
    val series = Series(id, "Cosmere")
    val books = BOOKS.map { book(it, id.value, sequence = null, year = null) }
    val listed = BOOKS - "held"
    return mock {
        every { observeHierarchy() } returns
            flowOf(SeriesHierarchy(series = [series], memberships = listed.map { SeriesBookRef(id.value, it) }))
        every { observeSeriesWithBooks(any()) } returns flowOf(SeriesWithBooks(series, books, emptyMap()))
        every { observeSeriesLineage(any()) } returns flowOf(SeriesLineage([], [], []))
    }
}

private suspend fun ReadingOrderEditorViewModel.awaitRows(count: Int) =
    withTimeout(30.seconds) {
        state.first { it is ReadingOrderEditorUiState.Ready && it.rows.size == count } as ReadingOrderEditorUiState.Ready
    }

/** Takes out [book], and returns its Undo. */
private suspend fun ReadingOrderEditorViewModel.remove(book: String) =
    withTimeout(30.seconds) {
        val ready = state.value.shouldBeInstanceOf<ReadingOrderEditorUiState.Ready>()
        removeEntry(ready.rows.first { it.book.id.value == book }.entryId)
        events.first().shouldBeInstanceOf<ReadingOrderEditorEvent.Removed>().undo
    }

private suspend fun ClientEngineScope.awaitEntries(
    id: ReadingOrderId,
    count: Int,
) = withTimeout(30.seconds) {
    readingOrderRepository.observeReadingOrders().first { all ->
        all.orders
            .single { it.id == id }
            .entries.size == count
    }
}

private suspend fun ClientEngineScope.order(id: ReadingOrderId) =
    readingOrderRepository
        .observeReadingOrders()
        .first()
        .orders
        .single { it.id == id }

private suspend fun ClientEngineScope.localBooks(id: ReadingOrderId) = order(id).entries.map { it.bookId.value }

private suspend fun ClientEngineScope.drainAll() {
    while (queue.observeQueueDepth().first() > 0) {
        queue.drain().sent shouldBeGreaterThan 0
    }
}

private fun <T> AppResult<T>.value(): T = shouldBeInstanceOf<AppResult.Success<T>>().data
