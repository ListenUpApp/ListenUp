package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.readingorder.BookStretch
import com.calypsan.listenup.client.domain.readingorder.JUST_FINISHED
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.UpNext
import com.calypsan.listenup.client.domain.readingorder.holdAllOf
import com.calypsan.listenup.client.domain.readingorder.nextAfterPart
import com.calypsan.listenup.client.domain.readingorder.orderCompletedByPart
import com.calypsan.listenup.client.domain.readingorder.partsCoverBook
import com.calypsan.listenup.client.domain.readingorder.partsFinishedWith
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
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

    /**
     * Whether the finished parts of its book, in the order that has [ended], cover the book, now that it has ended too. Not
     * while a part is left that the reader hasn't finished, however short it is.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeIsBookCovered(ended: PlayingPart): Flow<Boolean> =
        combine(
            readingOrders.observeReadingOrders(),
            observeFollowedReading()
                .map { it.orders.mapTo(HashSet()) { followed -> followed.order.id } }
                .distinctUntilChanged(),
        ) { all, followed -> all.otherPartsOfBook(ended, followed) }
            .distinctUntilChanged()
            .flatMapLatest { others ->
                readingOrders.observePartProgress(others.all).map { progress -> others.coverBook(ended, progress) }
            }
}

/**
 * The parts of a book besides one that has ended.
 *
 * @property inOrder those in the order that has the ended one.
 * @property inFollowed those in the orders the reader follows, which can be the same.
 */
private data class OtherParts(
    val inOrder: List<ReadingOrderEntry.Part>,
    val inFollowed: List<ReadingOrderEntry.Part>,
) {
    val all: List<ReadingOrderEntry.Part> = (inOrder + inFollowed).distinctBy { it.id }

    fun coverBook(
        ended: PlayingPart,
        progress: Map<ReadingOrderEntryId, PartProgress>,
    ): Boolean {
        val [finished, unfinished] = all.partition { progress[it.id] is PartProgress.Finished }
        val endedStretch = BookStretch(ended.startMs, ended.endMs)
        // A story heard under one entry is heard, also where another order has it as an entry of its own.
        val heard = finished.map { it.stretch } + endedStretch
        if (unfinished.any { !heard.holdAllOf(it.stretch) }) return false
        // One heard only under another order's entry doesn't count here: this order still shows it as unfinished.
        val heardInOrder = finished.filter { it in inOrder }.map { it.stretch } + endedStretch
        return partsCoverBook(heardInOrder, ended.bookDurationMs)
    }
}

/** The parts of the book of [ended] besides it, with the orders in [followed] for the followed ones. One the book has become too short for can't be heard, so it is left out. */
private fun ReadingOrders.otherPartsOfBook(
    ended: PlayingPart,
    followed: Set<ReadingOrderId>,
): OtherParts {
    val partsByOrder =
        orders.associateWith { order ->
            order.entries
                .filterIsInstance<ReadingOrderEntry.Part>()
                .filter { it.bookId == ended.bookId && it.id != ended.entryId && !it.isOutOfReach }
        }
    return OtherParts(
        inOrder = partsByOrder.filterKeys { order -> order.entries.any { it.id == ended.entryId } }.values.flatten(),
        inFollowed = partsByOrder.filterKeys { it.id in followed }.values.flatten(),
    )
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
