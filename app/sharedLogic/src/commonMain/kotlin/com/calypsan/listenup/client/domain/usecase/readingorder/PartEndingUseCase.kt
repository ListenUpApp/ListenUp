package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.BookStretch
import com.calypsan.listenup.client.domain.readingorder.orderCompletedByPart
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.UpNext
import com.calypsan.listenup.client.domain.readingorder.nextAfterPart
import com.calypsan.listenup.client.domain.readingorder.partsCoverBook
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.currentEpochMilliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * What the end of a part offers.
 *
 * @property next the entry to go on to, or null when the order has nothing left, or isn't followed.
 * @property book what to do with the part's book, or null when there is nothing left to do with it.
 * @property completed the name of the order the reader follows that has nothing left after the part, or null.
 */
internal data class PartEnding(
    val next: UpNext?,
    val book: PartEndingOffer?,
    val completed: String? = null,
)

/** What the end of a part offers to do with its book. */
internal enum class PartEndingOffer {
    /** Play on past the end of the part, as the book. */
    KeepPlaying,

    /** Finish the book, now that its parts have all been heard. Asked once: any answer settles it. */
    MarkBookFinished,
}

/** What comes after a part of a book, and whether hearing it has finished the book, which only the reader can say. */
internal class PartEndingUseCase(
    private val readingOrders: ReadingOrderRepository,
    private val observeFollowedReading: ObserveFollowedReadingUseCase,
    private val positions: PlaybackPositionRepository,
    private val nowMillis: () -> Long = ::currentEpochMilliseconds,
) {
    /** What the end of [ended] offers, live. */
    fun observe(ended: PlayingPart): Flow<PartEnding> =
        combine(
            observeFollowedReading(),
            observeIsBookCovered(ended),
            positions.observe(ended.bookId),
        ) { reading, isCovered, place ->
            PartEnding(
                next =
                    nextAfterPart(
                        finished = ended.entryId,
                        followed = reading.orders,
                        states = reading.states,
                        partStates = reading.partStates,
                    ),
                book =
                    when {
                        isCovered && place.isQuestionOpen() -> PartEndingOffer.MarkBookFinished
                        ended.endsInCredits -> null
                        else -> PartEndingOffer.KeepPlaying
                    },
                completed =
                    orderCompletedByPart(
                        finished = ended.entryId,
                        followed = reading.orders,
                        states = reading.states,
                        partStates = reading.partStates,
                    ),
            )
        }.distinctUntilChanged()

    /** The reader has finished [bookId], as its own "Mark as finished" has it. That answers the question too. */
    suspend fun markBookFinished(bookId: BookId): AppResult<Unit> =
        when (val marked = positions.markComplete(bookId)) {
            is AppResult.Success -> settle(bookId)
            is AppResult.Failure -> marked
        }

    /** The reader left the question whether they have finished [bookId]: it isn't asked again, on any device. */
    suspend fun settle(bookId: BookId): AppResult<Unit> =
        positions.savePlaybackState(bookId, PlaybackUpdate.SettlePartsQuestion(nowMillis()))

    /** Whether the finished parts of its book, in the order that has [ended], cover the book, now that it has ended too. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeIsBookCovered(ended: PlayingPart): Flow<Boolean> =
        readingOrders
            .observeReadingOrders()
            .map { all -> all.orders.firstOrNull { order -> order.entries.any { it.id == ended.entryId } } }
            .map { order -> order?.entries.orEmpty().filterIsInstance<ReadingOrderEntry.Part>() }
            .map { parts -> parts.filter { it.bookId == ended.bookId && it.id != ended.entryId } }
            .distinctUntilChanged()
            .flatMapLatest { others ->
                readingOrders.observePartProgress(others).map { progress ->
                    val finished = others.filter { progress[it.id] is PartProgress.Finished }.map { it.stretch }
                    partsCoverBook(finished + BookStretch(ended.startMs, ended.endMs), ended.bookDurationMs)
                }
            }
}

/** Whether the reader of a book at this place may be asked if they have finished it. */
private fun PlaybackPosition?.isQuestionOpen(): Boolean {
    if (this?.isFinished == true) return false
    val settledAtMs = this?.partsQuestionAtMs ?: return true
    return settledAtMs <= (listeningCountsFromMs ?: Long.MIN_VALUE)
}
