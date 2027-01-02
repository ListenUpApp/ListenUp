package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.domain.readingorder.OnTheShelf
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.UpNext
import com.calypsan.listenup.client.domain.readingorder.upNextCards
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderParts
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Home's Up next cards, live from Room. Only Home asks: a book the reader hasn't started is nothing to resume, so it
 * never joins Continue Listening, which the cars, the assistants and Resume also read. The whole of that list counts
 * here, also what is past the end of Home's row.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ObserveUpNextUseCase(
    private val observeFollowedReading: ObserveFollowedReadingUseCase,
    private val bookRepository: BookRepository,
    private val downloadRepository: DownloadRepository,
    private val homeRepository: HomeRepository,
    private val readingOrderParts: ReadingOrderParts,
) {
    operator fun invoke(): Flow<List<UpNextCard>> =
        observeFollowedReading()
            .flatMapLatest { reading ->
                if (reading.orders.isEmpty()) {
                    flowOf([])
                } else {
                    shelf().map { shelf ->
                        upNextCards(
                            followed = reading.orders,
                            states = reading.states,
                            partStates = reading.partStates,
                            shelf = shelf,
                            loaded = reading.loaded,
                        )
                    }
                }
            }.distinctUntilChanged()
            .flatMapLatest { upNext -> if (upNext.isEmpty()) flowOf([]) else cardsFor(upNext) }
            .distinctUntilChanged()

    private fun shelf(): Flow<List<OnTheShelf>> =
        homeRepository.observeContinueListening(Int.MAX_VALUE).flatMapLatest { items ->
            val partIds = items.mapNotNullTo(HashSet()) { it.partId() }
            readingOrderParts.observeParts(partIds).map { parts ->
                val stretches = parts.associate { it.id to it.stretch }
                items.map { item ->
                    OnTheShelf(
                        bookId = BookId(item.bookId),
                        stretch = item.partId()?.let(stretches::get),
                        positionMs = (item as? ContinueListeningItem.Ready)?.run { book.currentPositionMs },
                    )
                }
            }
        }

    private fun cardsFor(upNext: List<UpNext>): Flow<List<UpNextCard>> =
        combine(
            bookRepository.observeBookListItems(upNext.map { it.bookId.value }.distinct()),
            downloadRepository.observeAllStatuses(),
            readingOrderParts.observePartProgress(upNext.mapNotNull { it.part }),
        ) { books, downloads, progress ->
            val booksById = books.associateBy { it.id }
            upNext.mapNotNull { next -> booksById[next.bookId]?.let { next.toCard(it, downloads, progress) } }
        }
}

private fun ContinueListeningItem.partId(): ReadingOrderEntryId? =
    (this as? ContinueListeningItem.Ready)?.book?.part?.run { ReadingOrderEntryId(part.entryId) }

private fun UpNext.toCard(
    book: BookListItem,
    downloads: Map<String, BookDownloadStatus>,
    progress: Map<ReadingOrderEntryId, PartProgress>,
) = UpNextCard(
    orderId = orderId.value,
    orderName = orderName,
    number = number,
    total = total,
    seriesId = seriesId.value,
    bookId = bookId.value,
    title = book.title,
    authorNames = book.authorNames,
    narratorNames = book.narrators.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name },
    narratedByAi = book.narratedByAi,
    coverPath = book.coverPath,
    coverHash = book.coverHash,
    isDownloaded = downloads[bookId.value] is BookDownloadStatus.Completed,
    part = part?.toBookPart(),
    inProgress = part?.inProgress(progress),
)

private fun ReadingOrderEntry.Part.toBookPart() = BookPart(entryId = id.value, name = name)

private fun ReadingOrderEntry.Part.inProgress(progress: Map<ReadingOrderEntryId, PartProgress>): BookPartInProgress? =
    (progress[id] as? PartProgress.InProgress)?.let { BookPartInProgress(toBookPart(), it.percent, it.remainingMs) }
