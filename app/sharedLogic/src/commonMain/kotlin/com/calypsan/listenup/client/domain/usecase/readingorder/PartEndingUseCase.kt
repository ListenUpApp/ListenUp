package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.BookStretch
import com.calypsan.listenup.client.domain.readingorder.JUST_FINISHED
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.UpNext
import com.calypsan.listenup.client.domain.readingorder.nextAfterPart
import com.calypsan.listenup.client.domain.readingorder.orderCompletedByPart
import com.calypsan.listenup.client.domain.readingorder.partsCoverBook
import com.calypsan.listenup.client.domain.readingorder.partsFinishedWith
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
 * @property onward what the order goes on with.
 * @property onwardFromBook the same once the reader says that the part's whole book is finished: the book and every
 *   part of it are done with then, wherever they are in the order.
 * @property book what to do with the part's book, or null when there is nothing left to do with it.
 */
internal data class PartEnding(
    val onward: Onward,
    val onwardFromBook: Onward,
    val book: PartEndingOffer?,
)

/**
 * What comes after something in the orders the reader follows.
 *
 * @property next the entry to go on to, or null when the order has nothing left, or isn't followed.
 * @property completed the name of an order that has nothing left, or null.
 */
internal data class Onward(
    val next: UpNext? = null,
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
                onward = reading.onwardFrom(ended),
                onwardFromBook = reading.withBookFinished(ended.bookId).onwardFrom(ended),
                book =
                    when {
                        isCovered && place.isQuestionOpen() -> PartEndingOffer.MarkBookFinished
                        ended.endsInCredits -> null
                        else -> PartEndingOffer.KeepPlaying
                    },
            )
        }.distinctUntilChanged()

    /** The reader said at [atMs] that they have finished [bookId]. That answers the question too. */
    suspend fun markBookFinished(
        bookId: BookId,
        atMs: Long,
    ): AppResult<Unit> = positions.savePlaybackState(bookId, PlaybackUpdate.FinishedByParts(atMs))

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

/** This reading as it is once [book] is finished, and with it every part of it. */
private fun FollowedReading.withBookFinished(book: BookId): FollowedReading =
    copy(
        states = states + (book to JUST_FINISHED),
        partStates = partStates + orders.partsFinishedWith(book),
    )

private fun FollowedReading.onwardFrom(ended: PlayingPart) =
    Onward(
        next =
            nextAfterPart(
                finished = ended.entryId,
                followed = orders,
                states = states,
                partStates = partStates,
            ),
        completed =
            orderCompletedByPart(
                finished = ended.entryId,
                followed = orders,
                states = states,
                partStates = partStates,
            ),
    )

/** Whether the reader of a book at this place may be asked if they have finished it. */
private fun PlaybackPosition?.isQuestionOpen(): Boolean {
    if (this?.isFinished == true) return false
    val settledAtMs = this?.partsQuestionAtMs ?: return true
    return settledAtMs <= (listeningCountsFromMs ?: Long.MIN_VALUE)
}
