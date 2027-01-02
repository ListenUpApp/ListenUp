package com.calypsan.listenup.client.domain.usecase.series

import com.calypsan.listenup.client.core.formatSeriesSequence
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.NextInOrder
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.domain.readingorder.UpNext
import com.calypsan.listenup.client.domain.readingorder.nextAfter
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.usecase.readingorder.FollowedReading
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The book to go on to after [bookId], or null: the one derivation Home and Now Playing share. An order the reader
 * follows that holds the book answers first, with the book its own page would continue with. With none, or every one
 * of them finished, it is the next book in the book's first series.
 *
 * A held next book counts as none: Play next book must always be playable. Room only, so it answers offline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ObserveNextInSeriesUseCase internal constructor(
    private val bookRepository: BookRepository,
    private val seriesRepository: SeriesRepository,
    private val inboxRepository: InboxRepository,
    private val observeFollowedReading: () -> Flow<FollowedReading>,
) {
    operator fun invoke(bookId: String): Flow<NextInSeries?> =
        observeFollowedReading()
            .map { reading ->
                nextAfter(
                    finished = BookId(bookId),
                    followed = reading.orders,
                    states = reading.states,
                    partStates = reading.partStates,
                )
            }.distinctUntilChanged()
            .flatMapLatest { next -> if (next == null) nextInFirstSeries(bookId) else nextInOrder(next) }
            .distinctUntilChanged()

    private fun nextInOrder(next: UpNext): Flow<NextInSeries?> =
        bookRepository.observeBookListItems([next.bookId.value]).map { books ->
            val book = books.firstOrNull() ?: return@map null
            val series = book.series.firstOrNull()
            NextInSeries(
                bookId = book.id.value,
                title = book.title,
                coverPath = book.coverPath,
                coverHash = book.coverHash,
                narratorNames = book.narratorNamesOrNull(),
                narratedByAi = book.narratedByAi,
                seriesName = series?.seriesName.orEmpty(),
                sequenceLabel = series?.sequenceLabel,
                durationMs = next.part?.run { endMs - first.startMs } ?: book.duration,
                order = NextInOrder(next.orderName, next.number),
                part = next.part?.run { BookPart(entryId = id.value, name = name) },
            )
        }

    private fun nextInFirstSeries(bookId: String): Flow<NextInSeries?> =
        bookRepository
            .observeFirstSeriesId(bookId)
            .distinctUntilChanged()
            .flatMapLatest { seriesId ->
                if (seriesId == null) {
                    flowOf(null)
                } else {
                    combine(
                        seriesRepository.observeSeriesWithBooks(seriesId),
                        inboxRepository.observeHeldBookIds(),
                    ) { series, held ->
                        val next = series?.bookAfter(bookId) ?: return@combine null
                        if (next.id in held) return@combine null
                        NextInSeries(
                            bookId = next.id.value,
                            title = next.title,
                            coverPath = next.coverPath,
                            coverHash = next.coverHash,
                            narratorNames = next.narratorNamesOrNull(),
                            narratedByAi = next.narratedByAi,
                            seriesName = series.series.name,
                            sequenceLabel = series.sequenceFor(next.id.value)?.let(::formatSeriesSequence),
                            durationMs = next.duration,
                        )
                    }
                }
            }
}

private fun BookListItem.narratorNamesOrNull(): String? =
    narrators.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name }
