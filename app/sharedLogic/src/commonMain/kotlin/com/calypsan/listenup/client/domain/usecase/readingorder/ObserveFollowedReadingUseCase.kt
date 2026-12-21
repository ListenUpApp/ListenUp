package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.core.fallbackTo
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.readingorder.FollowedOrder
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderResolver
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import io.github.oshai.kotlinlogging.KotlinLogging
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

private val logger = KotlinLogging.logger {}

/** Matches how long a screen keeps its own state alive without a collector. */
private const val STOP_TIMEOUT_MS = 5_000L

/**
 * The orders the reader follows, and where they are with the books in them.
 *
 * @property states by book. One that isn't there is unfinished.
 */
internal data class FollowedReading(
    val orders: List<FollowedOrder> = [],
    val states: Map<BookId, BookReadingState> = emptyMap(),
)

/**
 * The reader's followed orders, live from Room. One pipeline however many ask, because Home's Up next and every
 * "what comes after this book" need the same answer.
 *
 * A reader who follows no order pays for one small query: the series hierarchy covers the whole library, so it is read
 * only once there is an order to place in it. A saved position changes no [BookReadingState], so playing emits nothing.
 *
 * A failure is logged and reads as following nothing, until the pipeline is next started.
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
            .distinctUntilChanged()
            .fallbackTo { e ->
                logger.error(e) { "Could not read the followed orders" }
                FollowedReading()
            }.flowOn(IODispatcher) // placing every order in the library's hierarchy: keep it off the collector (Main).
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
                val books = followed.flatMapTo(HashSet()) { order -> order.places.map { it.bookId } }
                combine(
                    readingOrderRepository.observeReadingStates(books),
                    loadedUnfinishedBook(),
                ) { states, loaded -> FollowedReading(followed, states.withLoaded(loaded)) }
            }

    /** The unfinished book in the player: its first position may take a while to be saved. */
    private fun loadedUnfinishedBook(): Flow<BookId?> =
        loadedBookRepository
            .observe()
            .filter { it != LoadedBook.Restoring }
            .map { loaded -> (loaded as? LoadedBook.Loaded)?.takeUnless { it.isFinished }?.let { BookId(it.bookId) } }
            .distinctUntilChanged()
}

private fun Map<BookId, BookReadingState>.withLoaded(loaded: BookId?): Map<BookId, BookReadingState> =
    if (loaded == null ||
        this[loaded] is BookReadingState.Finished
    ) {
        this
    } else {
        this + (loaded to BookReadingState.InProgress)
    }
