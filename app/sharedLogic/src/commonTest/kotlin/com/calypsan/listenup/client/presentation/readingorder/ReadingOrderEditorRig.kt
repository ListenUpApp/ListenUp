package com.calypsan.listenup.client.presentation.readingorder

import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.presentation.seriesdetail.cosmereRepository
import com.calypsan.listenup.client.presentation.seriesdetail.cosmereSeries
import com.calypsan.listenup.client.presentation.seriesdetail.library
import com.calypsan.listenup.client.presentation.seriesdetail.order
import com.calypsan.listenup.client.presentation.seriesdetail.reader
import com.calypsan.listenup.client.test.fake.FakeAddableBookSearch
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import com.calypsan.listenup.client.test.fake.FakeNetworkMonitor
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.client.test.fake.FakeReadingOrderRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle

/** Elantris, The Final Empire, Secret History and The Alloy of Law: "ultimate-0" to "ultimate-3". */
internal val ultimate: ReadingOrder =
    order("ultimate", "cosmere", "Ultimate Read Order", "Simon", "elantris", "final-empire", "secret-history", "alloy")

/** [FakeReadingOrderRepository], except that a write can be held up, and a save that rearranges is on record. */
internal class HeldUpOrders(
    private val orders: FakeReadingOrderRepository,
) : ReadingOrderRepository by orders {
    /** Runs inside every rearranging, rename and delete, before it takes effect. */
    var beforeWriting: suspend () -> Unit = {}

    /** Runs inside every rearranging, once it has taken effect and before the caller hears of it. */
    var afterRearranging: suspend () -> Unit = {}

    /** The entry ids of every reorder asked for. */
    val reorders = mutableListOf<List<String>>()

    /** Every name a rename was asked for, as given, at the moment it was asked. */
    val renames = mutableListOf<String>()

    /** While true, a new read of the orders never answers, as when the page is closing before the read returns. */
    var readsHang = false

    override fun observeReadingOrders(): Flow<ReadingOrders> =
        flow { if (readsHang) awaitCancellation() else emitAll(orders.observeReadingOrders()) }

    override suspend fun reorder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> {
        reorders += orderedEntryIds.map { it.value }
        beforeWriting()
        return orders.reorder(id, orderedEntryIds).also { afterRearranging() }
    }

    override suspend fun rename(
        id: ReadingOrderId,
        name: String,
    ): AppResult<Unit> {
        renames += name
        beforeWriting()
        return orders.rename(id, name)
    }

    override suspend fun delete(id: ReadingOrderId): AppResult<Unit> {
        beforeWriting()
        return orders.delete(id)
    }
}

/** An open editor, over a repository that applies what it is told. */
internal class OpenEditor(
    val testScope: TestScope,
    val viewModel: ReadingOrderEditorViewModel,
    val orders: FakeReadingOrderRepository,
    val writes: HeldUpOrders,
    val access: FakePermissionsRepository,
    val network: FakeNetworkMonitor,
    val availabilities: FakeFeatureAvailabilities,
    val errorBus: ErrorBus,
    val books: MutableStateFlow<List<BookListItem>>,
) {
    val ready get() = viewModel.state.value.shouldBeInstanceOf<ReadingOrderEditorUiState.Ready>()

    /** The books the editor lists, in order. */
    val listed get() = ready.rows.map { it.book.id.value }

    val picker get() = viewModel.addBooks.value.shouldBeInstanceOf<AddBooksUiState.Ready>()

    /** The books of the order as stored, in order. */
    val stored get() =
        orders.readingOrders.value.orders
            .single()
            .entries
            .map { it.bookId.value }

    /** A sync echo: the order as another device, or the server, now has it. */
    fun echo(change: (ReadingOrder) -> ReadingOrder) =
        orders.readingOrders.update { it.copy(orders = it.orders.map(change)) }

    /** Closes the screen: its ViewModel is cleared, as a platform clears it. */
    fun leave() = ViewModelStore().apply { put("editor", viewModel) }.clear()

    fun failWith(error: AppError?) {
        orders.editFailure = error
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.openEditor(
    readingOrders: ReadingOrders = ReadingOrders([ultimate]),
    readerId: String = "maker",
    isAdmin: Boolean = false,
    cosmere: List<BookListItem> = library,
    held: Set<String> = emptySet(),
    guests: List<BookListItem> = [],
    chapters: Map<String, List<Chapter>> = emptyMap(),
    series: List<Series> = cosmereSeries,
): OpenEditor {
    val orders = FakeReadingOrderRepository(MutableStateFlow(readingOrders))
    val writes = HeldUpOrders(orders)
    val access = FakePermissionsRepository(Permission.MAKE_READING_ORDERS)
    val network = FakeNetworkMonitor()
    val availabilities = FakeFeatureAvailabilities()
    val errorBus = ErrorBus()
    val books = MutableStateFlow(cosmere)
    val viewModel =
        ReadingOrderEditorViewModel(
            orderId = "ultimate",
            readingOrderRepository = writes,
            bookRepository = FakeBookRepository(cosmere + guests, chapters),
            addableBooks = FakeAddableBookSearch(cosmere + guests, chapters),
            seriesRepository = cosmereRepository(books, held, series),
            userRepository = FakeUserRepository().apply { currentUser.value = reader(readerId, isAdmin) },
            permissionsRepository = access,
            networkMonitor = network,
            availabilities = availabilities,
            errorBus = errorBus,
        )
    backgroundScope.launch { viewModel.state.collect { } }
    backgroundScope.launch { viewModel.addBooks.collect { } }
    advanceUntilIdle()
    return OpenEditor(
        testScope = this,
        viewModel = viewModel,
        orders = orders,
        writes = writes,
        access = access,
        network = network,
        availabilities = availabilities,
        errorBus = errorBus,
        books = books,
    )
}
