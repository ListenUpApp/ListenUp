package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.readingorder.FollowedOrder
import com.calypsan.listenup.client.domain.readingorder.LoadedReading
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderResolver
import com.calypsan.listenup.client.domain.readingorder.toReadingState
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

/** Matches how long a screen keeps its own state alive without a collector. */
private const val STOP_TIMEOUT_MS = 5_000L

/**
 * The orders the reader follows, and where they are with the books in them.
 *
 * @property states by book. One that isn't there is unfinished.
 * @property partStates the same for the parts of books in them, by entry.
 * @property loaded what is in the player. It counts as in progress in the states.
 */
internal data class FollowedReading(
    val orders: List<FollowedOrder> = [],
    val states: Map<BookId, BookReadingState> = emptyMap(),
    val partStates: Map<ReadingOrderEntryId, BookReadingState> = emptyMap(),
    val loaded: LoadedReading = LoadedReading(),
)

/**
 * The reader's followed orders, live from Room. One pipeline however many ask, because Home's Up next and every
 * "what comes after this book" need the same answer.
 *
 * A reader who follows no order pays for one small query: the series hierarchy covers the whole library, so it is read
 * only once there is an order to place in it. A saved position changes no [BookReadingState] short of a book's end
 * credits, so playing emits nothing until then.
 *
 * A failure is logged and reads as following nothing until a retry succeeds.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ObserveFollowedReadingUseCase(
    private val readingOrderRepository: ReadingOrderRepository,
    private val seriesRepository: SeriesRepository,
    private val loadedBookRepository: LoadedBookRepository,
    scope: CoroutineScope,
) {
    private val reading: Flow<FollowedReading> =
        readingOrderRepository
            .observeChoices()
            .map { choices -> choices.values.any { it is ReadingOrderChoice.UserMade } }
            .distinctUntilChanged()
            .flatMapLatest { follows -> if (follows) followedReading() else flowOf(FollowedReading()) }
            .resubscribeOnFailure("The followed reading orders") { emit(FollowedReading()) }
            .distinctUntilChanged()
            .flowOn(IODispatcher) // placing every order in the library's hierarchy: keep it off the collector (Main).
            .shareIn(
                scope = scope,
                // A late collector must not see where the reader was when the last one left.
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS, replayExpirationMillis = 0),
                replay = 1,
            )

    operator fun invoke(): Flow<FollowedReading> = reading

    private fun followedReading(): Flow<FollowedReading> =
        combine(
            seriesRepository.observeHierarchy(),
            readingOrderRepository.observeReadingOrders(),
        ) { hierarchy, orders -> hierarchy to orders }
            // A burst of synced books needs one answer, not one each.
            .conflate()
            .map { [hierarchy, orders] -> ReadingOrderResolver(hierarchy, orders).followed() }
            .distinctUntilChanged()
            .flatMapLatest { followed ->
                val [parts, books] = followed.flatMap { it.places }.partition { it.part != null }
                combine(
                    readingOrderRepository.observeReadingStates(books.mapTo(HashSet()) { it.bookId }),
                    observePartStates(parts.mapNotNull { it.part }),
                    loaded(),
                ) { states, partStates, loaded ->
                    FollowedReading(
                        orders = followed,
                        states = states.withLoaded(loaded.book),
                        partStates = partStates.withLoaded(loaded.part),
                        loaded = loaded,
                    )
                }
            }

    private fun observePartStates(
        parts: List<ReadingOrderEntry.Part>,
    ): Flow<Map<ReadingOrderEntryId, BookReadingState>> =
        readingOrderRepository
            .observePartProgress(parts)
            .map { progress -> progress.mapValues { it.value.toReadingState() } }
            .distinctUntilChanged()

    /** What is in the player, a part or an unfinished book: its first position may take a while to be saved. */
    private fun loaded(): Flow<LoadedReading> =
        loadedBookRepository
            .observe()
            .filter { it != LoadedBook.Restoring }
            .map { loaded ->
                when {
                    loaded !is LoadedBook.Loaded -> LoadedReading()
                    loaded.part != null -> LoadedReading(part = loaded.part)
                    loaded.isFinished -> LoadedReading()
                    else -> LoadedReading(book = BookId(loaded.bookId))
                }
            }.distinctUntilChanged()
}

private fun <K> Map<K, BookReadingState>.withLoaded(loaded: K?): Map<K, BookReadingState> =
    if (loaded == null ||
        this[loaded] is BookReadingState.Finished
    ) {
        this
    } else {
        this + (loaded to BookReadingState.InProgress)
    }
