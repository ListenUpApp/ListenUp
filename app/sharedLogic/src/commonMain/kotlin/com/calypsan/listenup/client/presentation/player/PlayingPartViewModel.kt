package com.calypsan.listenup.client.presentation.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.readingorder.HeardWhen
import com.calypsan.listenup.client.domain.readingorder.UpNext
import com.calypsan.listenup.client.domain.readingorder.savedPlaceOf
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ListeningHistoryRepository
import com.calypsan.listenup.client.domain.usecase.readingorder.Onward
import com.calypsan.listenup.client.domain.usecase.readingorder.PartEnding
import com.calypsan.listenup.client.domain.usecase.readingorder.PartEndingOffer
import com.calypsan.listenup.client.domain.usecase.readingorder.PartEndingUseCase
import com.calypsan.listenup.client.playback.HEARD_TO_SETTLE_MS
import com.calypsan.listenup.client.playback.JumpUndo
import com.calypsan.listenup.client.playback.PartsOnRecord
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.playback.PlayedNext
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.playback.WhatPlays
import com.calypsan.listenup.client.playback.goesOnAt
import com.calypsan.listenup.client.playback.isUnderWay
import com.calypsan.listenup.client.playback.playWholeBook
import com.calypsan.listenup.client.playback.skipTargetMs
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.client.presentation.readingorder.PartStarter
import com.calypsan.listenup.client.presentation.readingorder.PartStarterEvent
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What a player shows and does differently while a part of a book plays as an entry of its own in a reading order: a
 * story of a collection, say. It stands beside [PlayerViewModel], which answers for the book the part is in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayingPartViewModel internal constructor(
    private val session: PlayerSession,
    private val placeJump: PlaceJump,
    private val progressTracker: ProgressTracker,
    private val partEnding: PartEndingUseCase,
    private val partsOnRecord: PartsOnRecord,
    private val whatPlays: WhatPlays,
    history: ListeningHistoryRepository,
    private val books: BookRepository,
    private val errorBus: ErrorBus,
) : ViewModel() {
    /** Whether the reader has finished the whole book: asked once per ending, on the page that says the part is over. */
    private val question = MutableStateFlow<BookQuestion?>(null)

    private val storyStarter =
        PartStarter(
            partsOnRecord = partsOnRecord,
            placeJump = placeJump,
            history = history,
            errorBus = errorBus,
            scope = viewModelScope,
        )

    /**
     * What came of [playNext] going on with a part, as [PartStarterEvent] says: offer its way back, or ask. One
     * collector, for as long as this view model.
     */
    val storyStarts: Flow<PartStarterEvent> get() = storyStarter.events

    private val partLeft = MutableStateFlow<PartLeft?>(null)
    private var wayBack: JumpUndo? = null
    private var offeringWayBack: Job? = null
    private var picking: Job? = null

    /** The loaded book's phase and the part it is played as: a part of any other book is not what the player shows. */
    private val shown: Flow<Pair<PlayerPhase?, PlayingPart?>> =
        combine(session.state, session.playingPart) { state, part ->
            val loaded = state as? PlayerSessionState.Loaded
            loaded?.phase to part?.takeIf { it.bookId == loaded?.bookId }
        }.distinctUntilChanged()

    private val shownPart: Flow<PlayingPart?> = shown.map { [_, part] -> part }.distinctUntilChanged()

    /** The part the loaded book is played as, at this moment. */
    private val loadedPart: PlayingPart? get() =
        session.playingPart.value?.takeIf {
            it.bookId == session.currentBookId
        }

    private val endedPart: Flow<PlayingPart?> =
        shown.map { [phase, part] -> part?.takeIf { phase == PlayerPhase.Finished } }.distinctUntilChanged()

    private val ending: Flow<PartEnded?> =
        endedPart
            .onEach { part ->
                // However the ended part was left, with a remote's own Play key too, the question isn't asked again.
                if (question.value?.part != part) settleQuestion(next = null)
            }.flatMapLatest { part -> part?.let(::observeEnding) ?: flowOf(null) }

    private val canComeBack: Flow<Boolean> =
        shownPart
            .map { it?.bookId }
            .distinctUntilChanged()
            .flatMapLatest { bookId -> bookId?.let(placeJump::observeCanTakeBack) ?: flowOf(false) }

    /** The part that plays, its end, and the way back to one that was left. */
    val uiState: StateFlow<PlayingPartUiState> =
        combine(
            flow = shownPart,
            flow2 = ending,
            flow3 = partLeft,
            flow4 = canComeBack,
        ) { part, ending, left, canComeBack ->
            when {
                part != null && ending?.part == part -> PlayingPartUiState.Ended(ending)
                part != null -> PlayingPartUiState.Playing(part, canComeBack)
                left != null -> PlayingPartUiState.Left(left)
                else -> PlayingPartUiState.WholeBook
            }
        }.stateIn(viewModelScope, WhileSubscribedForUi, PlayingPartUiState.WholeBook)

    private fun observeEnding(ended: PlayingPart): Flow<PartEnded> =
        partEnding
            .observe(ended)
            .onEach { ending ->
                if (ending.book == PartEndingOffer.MarkBookFinished) {
                    question.compareAndSet(null, BookQuestion.Asked(ended))
                }
            }.combine(question) { ending, question -> AnsweredEnding(ending, question) }
            .distinctUntilChanged()
            .flatMapLatest { answered ->
                answered.onward.next
                    .withBook()
                    .map { answered to it }
            }.let { endings ->
                combine(
                    flow = endings,
                    flow2 = session.partEndedWithTimer,
                    flow3 = partsOnRecord.observeLastHeard(ended),
                ) { [answered, next], isTimerUp, heard ->
                    PartEnded(
                        part = ended,
                        next = next,
                        completedOrder = answered.onward.completed,
                        book = answered.ending.offerFor(ended, answered.question),
                        isTimerUp = isTimerUp,
                        listened = heard.since(ended.chosenAtMs),
                    )
                }
            }

    private fun UpNext?.withBook(): Flow<PartEndedNext?> =
        if (this == null) {
            flowOf(null)
        } else {
            books.observeBookListItems([bookId.value]).map { found -> found.firstOrNull()?.let(::toNext) }
        }

    // ── Playing ──────────────────────────────────────────────────────────────────────────────────────

    /**
     * Play [bookId], picked as the book somewhere. Partway through a part of it, that goes on; a part that has ended
     * starts over. Otherwise, and once the whole book is finished, the book itself plays. [onPicked] is called once the
     * player has been told, and no longer has the book from before.
     */
    fun play(
        bookId: BookId,
        onPicked: () -> Unit = {},
    ) {
        pick {
            whatPlays.of(bookId).part?.let(placeJump::goOnWith) ?: session.playBook(bookId, startAtMs = null)
            onPicked()
        }
    }

    /** The part that [play] goes on with and what is left of it, live; null when it plays the book itself. */
    fun observePicked(bookId: BookId): Flow<PickedPart?> =
        whatPlays
            .observe(bookId)
            .map { next -> next.part?.let { PickedPart(it.name, leftMs = leftOf(it, next)) } }
            .distinctUntilChanged()

    /** What is left of [part], which picking its book plays [next], from where that goes on, or 0 when it starts over. */
    private suspend fun leftOf(
        part: PlayingPart,
        next: PlayedNext,
    ): Long {
        val place = next.place
        val player = session.loadedNow?.takeIf { it.bookId == part.bookId && it.isEngineBound }
        // The player goes on with what it has. Anything else it loads, from the place that is on record.
        val isHeld = player != null && player.phase != PlayerPhase.Finished && !next.isElsewhere
        val goesOnAt =
            if (isHeld) {
                place?.positionMs ?: part.startMs
            } else {
                partsOnRecord.goesOnAt(
                    part = part,
                    saved = place?.run { savedPlaceOf(positionMs, effectiveLastPlayedAtMs, readingOrderEntryId) },
                )
            }
        return goesOnAt?.let(part::leftMs) ?: 0L
    }

    /**
     * Which end of the part that plays a skip made now is cut short by, or null when it goes as far as it says. Ask
     * before skipping.
     */
    fun endReachedBySkip(isForward: Boolean): PartEdge? {
        val part = loadedPart ?: return null
        val target =
            skipTargetMs(
                currentPositionMs = session.positionMs.value,
                seconds = if (isForward) session.skipForwardSec.value else session.skipBackwardSec.value,
                speed = session.speed.value,
                totalDurationMs = session.durationMs.value,
                forward = isForward,
            )
        return when {
            isForward && part.isAtEnd(target) -> PartEdge.End
            !isForward && target < part.startMs -> PartEdge.Start
            else -> null
        }
    }

    /**
     * Play [bookId] from [startMs], the start of a chapter picked from the book's list. One in the part that is loaded
     * plays in the part; any other leaves it, with a way back.
     */
    fun playFrom(
        bookId: BookId,
        startMs: Long,
    ) {
        picking?.cancel()
        val part = session.playingPart.value?.takeIf { it.bookId == bookId }
        when {
            part == null -> {
                session.playBook(bookId, startMs)
            }

            part.holds(startMs) -> {
                session.seekTo(startMs)
                if (session.loadedNow?.run { phase.isUnderWay } != true) session.playPause()
            }

            else -> {
                leave(part, startMs)
            }
        }
    }

    /** Go to chapter [index] of the loaded book, as a player's own chapter list does: see [playFrom]. */
    fun goToChapter(index: Int) {
        val part = loadedPart
        val startMs =
            session.chapters.value
                .getOrNull(index)
                ?.startTime ?: return
        if (part == null || part.holds(startMs)) session.seekToChapter(index) else leave(part, startMs)
    }

    // ── Leaving a part, and the way back ─────────────────────────────────────────────────────────────

    private fun leave(
        part: PlayingPart,
        startMs: Long,
    ) {
        val bookId = part.bookId
        val left = PartLeft(part.bookId, part.name, chapterNumberNow())
        val heardBeforeMs = progressTracker.listen.heardMs(bookId)
        val undo = placeJump.jump(bookId, startMs)
        dropWayBack()
        wayBack = undo
        offeringWayBack =
            viewModelScope.launch {
                if (!undo.awaitPlaying() || !undo.canUndo()) return@launch
                partLeft.value = left
                val spent =
                    launch {
                        undo.awaitSpent()
                        dropWayBack()
                    }
                combine(session.state, session.playingPart, session.positionMs) { state, playing, _ ->
                    (state as? PlayerSessionState.Loaded)?.bookId != bookId || playing != null ||
                        progressTracker.listen.heardMs(bookId) - heardBeforeMs >= HEARD_TO_SETTLE_MS
                }.first { isOver -> isOver }
                spent.cancel()
                undo.letGo()
                dropWayBack()
            }
    }

    private fun chapterNumberNow(): Int? =
        session.currentChapter.value?.let { ChapterNumbers.of(session.chapters.value).numberAt(it.index) }

    private fun dropWayBack() {
        partLeft.value = null
        wayBack = null
        offeringWayBack?.cancel()
        offeringWayBack = null
    }

    /** Back to the part that was left for another chapter, where it was left. */
    fun returnToPart() {
        val undo = wayBack ?: return
        dropWayBack()
        undo.undo()
    }

    // ── The end of a part ────────────────────────────────────────────────────────────────────────────

    /** [playNext] without asking first, for a player that offers the way back. */
    fun playNext() {
        playNext(askFirst = false)
    }

    /**
     * Go on to what comes next in the reading order. A part starts as every other does: its way back is in
     * [storyStarts], and with [askFirst] one that would lose a place in its book only asks there. The answer is to call
     * this again without it. A whole book goes on from where it was left, so its place stays.
     *
     * A part that has just gone from the order plays nothing and says so: its whole book is not what the page offered,
     * and what it offers instead shows in a moment.
     */
    fun playNext(askFirst: Boolean) {
        val next = uiState.value.ending?.next ?: return
        val entryId = next.partEntryId
        picking?.cancel()
        if (entryId == null) {
            session.playWholeBook(BookId(next.bookId))
        } else {
            storyStarter.play(entryId, askFirst)
        }
    }

    /** Go on past the end of the part, as the book. */
    fun keepPlayingTheBook() {
        session.partPlay.keepPlaying()
    }

    /** Hear the part that has ended again, from its start. */
    fun listenAgain() {
        loadedPart?.let(placeJump::goOnWith)
    }

    /** Yes, the whole book is finished. That is saved once the page is left, so until then it can be taken back. */
    fun markBookFinished() {
        val asked = question.value as? BookQuestion.Asked ?: return
        val marked = BookQuestion.Marked(asked.part)
        if (!question.compareAndSet(asked, marked)) return
        val isStillThem = placeJump.sameListener()
        val pressedAtMs = currentEpochMilliseconds()
        progressTracker.heldFinish.hold(asked.part.bookId) { if (isStillThem()) saveFinish(marked, pressedAtMs) }
    }

    private suspend fun saveFinish(
        marked: BookQuestion.Marked,
        pressedAtMs: Long,
    ) {
        when (val saved = partEnding.markBookFinished(marked.part.bookId, pressedAtMs)) {
            is AppResult.Success -> {
                question.compareAndSet(marked, BookQuestion.Left(marked.part, isBookFinished = true))
            }

            is AppResult.Failure -> {
                question.compareAndSet(marked, BookQuestion.Asked(marked.part, hasFailed = true))
                errorBus.emit(saved.error)
            }
        }
    }

    /** Take back [markBookFinished]. The question stands again. */
    fun undoMarkBookFinished() {
        val marked = question.value as? BookQuestion.Marked ?: return
        if (progressTracker.heldFinish.takeBack()) question.compareAndSet(marked, BookQuestion.Asked(marked.part))
    }

    /**
     * Save what was marked, if anything was, as the listener may not come back to the page: the television is switched
     * off, or something else is on it. A question they haven't answered stays open.
     */
    fun keepMark() {
        if (question.value is BookQuestion.Marked) progressTracker.heldFinish.saveLater()
    }

    override fun onCleared() {
        keepMark()
    }

    /** The listener left the page that says the part is over: the question whether the book is finished goes with it. */
    fun leaveEnding() {
        question.value?.let { settleQuestion(next = BookQuestion.Left(it.part)) }
    }

    private fun settleQuestion(next: BookQuestion?) {
        when (val asked = question.value) {
            is BookQuestion.Marked -> {
                keepMark()
                // Saving it says what the page shows from then on.
                if (next == null) question.value = null
            }

            is BookQuestion.Asked if asked.hasFailed -> {
                if (next == null) question.value = null
            }

            is BookQuestion.Asked -> {
                question.value = next
                viewModelScope.launch {
                    val settled = partEnding.settle(asked.part.bookId)
                    if (settled is AppResult.Failure) errorBus.emit(settled.error)
                }
            }

            is BookQuestion.Left, null -> {
                question.value = next
            }
        }
    }

    private fun pick(play: suspend () -> Unit) {
        picking?.cancel()
        picking = viewModelScope.launch { play() }
    }
}

/** Whether the reader has finished the book that [part], which has ended, is in. */
private sealed interface BookQuestion {
    val part: PlayingPart

    /** Not yet, or they have and it [hasFailed] to be saved: then leaving is no answer, and it is asked again. */
    data class Asked(
        override val part: PlayingPart,
        val hasFailed: Boolean = false,
    ) : BookQuestion

    /** They have, and can still take it back. */
    data class Marked(
        override val part: PlayingPart,
    ) : BookQuestion

    /** They left it, or their answer, that the book [isBookFinished], is saved. */
    data class Left(
        override val part: PlayingPart,
        val isBookFinished: Boolean = false,
    ) : BookQuestion
}

/** The [ending] of a part, with what the reader said to its [question]. */
private data class AnsweredEnding(
    val ending: PartEnding,
    val question: BookQuestion?,
) {
    /** What comes next. Their word that the book is finished counts before it is saved, and until that has been read. */
    val onward: Onward
        get() {
            val isBookFinished =
                question is BookQuestion.Marked || (question as? BookQuestion.Left)?.isBookFinished == true
            return if (isBookFinished) ending.onwardFromBook else ending.onward
        }
}

private fun PartEnding.offerFor(
    ended: PlayingPart,
    question: BookQuestion?,
): PartEndedBook {
    val keepPlaying = if (ended.endsInCredits) PartEndedBook.Over else PartEndedBook.KeepPlaying
    return when (question) {
        is BookQuestion.Asked -> PartEndedBook.MarkFinished

        is BookQuestion.Marked -> PartEndedBook.MarkedFinished

        // What saves the answer may not have landed yet.
        is BookQuestion.Left -> keepPlaying

        null -> if (book == PartEndingOffer.MarkBookFinished) PartEndedBook.MarkFinished else keepPlaying
    }
}

private fun UpNext.toNext(book: BookListItem) =
    PartEndedNext(
        orderName = orderName,
        number = number,
        total = total,
        bookId = bookId.value,
        bookTitle = book.title,
        partEntryId = part?.id,
        partName = part?.name,
        durationMs = if (part == null) book.duration else part.stretch.run { endMs - startMs },
        coverPath = book.coverPath,
        coverHash = book.coverHash,
    )

/** The last of a part is stored a moment after it ends. Until then this is a time from before it was chosen: null. */
private fun HeardWhen?.since(chosenAtMs: Long): PartListened? =
    if (this == null || endedAtMs < chosenAtMs) null else PartListened(startedAtMs, endedAtMs)

/** What [PlayingPartViewModel] has to show. */
sealed interface PlayingPartUiState {
    /** The part of the loaded book that plays, or null when it is the book itself. */
    val part: PlayingPart? get() = null

    /** What [part] ends with, once it has. */
    val ending: PartEnded? get() = null

    /** The part that was left for a chapter outside it, for as long as there is a way back to it. */
    val left: PartLeft? get() = null

    /** Whether leaving [part] for another chapter has a way back. */
    val canComeBack: Boolean get() = false

    /** Nothing: a book plays as itself, or none does. */
    data object WholeBook : PlayingPartUiState

    /** A part plays, or is paused. For a moment also one that has ended, until what comes after it was read. */
    data class Playing(
        override val part: PlayingPart,
        override val canComeBack: Boolean = false,
    ) : PlayingPartUiState

    /** A part has ended. */
    data class Ended(
        override val ending: PartEnded,
    ) : PlayingPartUiState {
        override val part: PlayingPart get() = ending.part
    }

    /** The book plays from a chapter that the listener left a part for. */
    data class Left(
        override val left: PartLeft,
    ) : PlayingPartUiState
}

/**
 * The end of a part.
 *
 * @property next what the reading order goes on with, or null when it has nothing left, or isn't followed.
 * @property completedOrder the name of the followed order that has nothing left after the part, or null.
 * @property isTimerUp whether the sleep timer was up there too.
 * @property listened when they heard it this time, for "Finished today · 6h 17m · 8 Dec – 14 Dec". Null when that isn't
 *   known: show the length alone.
 */
data class PartEnded(
    val part: PlayingPart,
    val next: PartEndedNext?,
    val completedOrder: String?,
    val book: PartEndedBook,
    val isTimerUp: Boolean,
    val listened: PartListened? = null,
)

/** When a listener began a part, and when they heard the last of it. */
data class PartListened(
    val startedAtMs: Long,
    val finishedAtMs: Long,
)

/** An end of a part. */
enum class PartEdge {
    /** Where it begins. */
    Start,

    /** Where it stops. */
    End,
}

/** The part of a book, by its [name], that picking the book plays: on from [leftMs] before its end, or over again at 0. */
data class PickedPart(
    val name: String,
    val leftMs: Long,
)

/** What the end of a part offers to do with the book. */
enum class PartEndedBook {
    /** Play on past the end of the part. */
    KeepPlaying,

    /** Every part has been heard: finish the book. */
    MarkFinished,

    /** It was marked as finished, which can be undone for as long as the page shows. */
    MarkedFinished,

    /** Nothing: only the book's end follows. */
    Over,
}

/**
 * Entry [number] of [total] in the order [orderName], which comes after a part that has ended.
 *
 * @property partEntryId the entry, when it is a part of the book; null for a whole book.
 * @property partName the name of that part, or null for a whole book.
 * @property durationMs how long the entry is.
 */
data class PartEndedNext(
    val orderName: String,
    val number: Int,
    val total: Int,
    val bookId: String,
    val bookTitle: String,
    val partEntryId: ReadingOrderEntryId?,
    val partName: String?,
    val durationMs: Long,
    val coverPath: String?,
    val coverHash: String?,
)

/**
 * A part of [bookId] that the listener left for a chapter outside it.
 *
 * @property chapterNumber the number of the chapter they were in, or null when it has none.
 */
data class PartLeft(
    val bookId: BookId,
    val name: String,
    val chapterNumber: Int?,
)
