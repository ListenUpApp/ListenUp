package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.core.BookId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How long [PlaybackStarter] waits for audio to move before it answers that the book could not start, and how long an
 * assistant's whole call takes at most ([com.calypsan.listenup.client.assistant.AssistantDeadline]).
 *
 * An assistant waits on the answer, and a fallback (opening ListenUp to play there) is only worth anything if it
 * arrives while the assistant still listens: `cmd app_function` gives up after 30 s, so the bound sits well inside
 * that. When the bound passes with the start still on its way, [PlaybackStarter.playAndAwait] calls it off with the
 * answer, while [PlaybackStarter.playAndReport] answers that it is still starting and leaves it running.
 */
internal val HEADLESS_START_BOUND: Duration = 15.seconds

/**
 * Starts a book for an assistant's function, which has no screen, and answers only once audio is moving.
 *
 * Such a call is the one window in which Android lets playback start from the background: it exempts the media
 * foreground-service start only while the system holds the calling service bound. A command that returned before the
 * engine played would start the audio after that window closed, where it is refused. So [playAndAwait] and
 * [resumeAndAwait] suspend until [PlayerSession] says the book is playing, its start fails, the listener takes it over,
 * or the bound passes, and a start the bound outlasts, or whose caller is cancelled first, is called off rather than
 * left to begin where it would be refused.
 *
 * iOS has a window of another kind: its App Intents play inside the app, but a process iOS woke for one may be suspended
 * as soon as the intent answers, unless audio runs by then or the app has asked for background time. [playAndReport] and
 * [resumeAndReport] answer within the bound just the same, but report a start still on its way
 * ([StartProgress.StillStarting]) and leave it to play when ready; the iOS app then holds background time until it plays
 * or fails (`PlaybackController.swift`).
 */
class PlaybackStarter(
    private val session: PlayerSession,
    private val loadedBooks: LoadedBookRepository,
    private val homeRepository: HomeRepository,
    private val bookRepository: BookRepository,
    private val inboxRepository: InboxRepository,
) {
    /**
     * Play [bookId] from where the listener left it, and answer when it is playing, or why it did not start.
     *
     * A listener who pauses or closes the book before it plays, or starts another, has taken the start over. That is
     * no failure, so it answers [StartEnding.TakenOver], at once. Their Play of the same book is not one: the answer is
     * still whether it plays.
     *
     * A book this device does not have, or no longer has, answers [BookError.NotFound], and one held for review
     * [BookError.HeldForReview]; neither touches the player, so whatever is playing goes on. A start still not
     * playing after [within] is called off and answers [PlaybackError.CouldNotStart]; one whose caller is cancelled
     * first is called off too. With no time at all to wait ([within] not positive), nothing is started and the answer
     * is [PlaybackError.CouldNotStart] at once.
     */
    suspend fun playAndAwait(
        bookId: BookId,
        within: Duration = HEADLESS_START_BOUND,
    ): AppResult<StartEnding> {
        refusal(bookId)?.let { return AppResult.Failure(it) }
        if (!within.isPositive()) {
            return AppResult.Failure(PlaybackError.CouldNotStart(debugInfo = "no time left to start ${bookId.value}"))
        }
        val start = CallerStart(bookId)
        var ending: AppResult<StartEnding>? = null
        try {
            ending = answerWithin(start, within) { before -> endingOf(start, before) }
        } finally {
            // The window to start audio closes with this answer, or with the caller giving up first (a cancelled
            // call): a start that went on would begin where it is refused.
            if (ending == null) session.abandonStart(start)
        }
        return ending ?: AppResult.Failure(
            PlaybackError.CouldNotStart(debugInfo = "${bookId.value} was not playing $within after the start"),
        )
    }

    /**
     * Resume listening, as the system's resume entries do: the loaded book, else the first book on Continue
     * Listening. Answers as [playAndAwait] does for that book, or `null` when there is nothing to resume.
     */
    suspend fun resumeAndAwait(within: Duration = HEADLESS_START_BOUND): AppResult<StartEnding?> =
        resumeWith { playAndAwait(it, within) }

    /**
     * Play [bookId], and answer within [within] how far it got: playing, or still on its way
     * ([StartProgress.StillStarting]), which is never called off and plays once ready; or why it can't start,
     * refused as [playAndAwait] refuses it, before the player is touched.
     */
    internal suspend fun playAndReport(
        bookId: BookId,
        within: Duration = HEADLESS_START_BOUND,
    ): AppResult<StartProgress> {
        refusal(bookId)?.let { return AppResult.Failure(it) }
        val outcome =
            answerWithin(CallerStart(bookId), within) { before -> session.state.startOutcome(bookId, before) }
        return outcome?.map { StartProgress.Playing(it) } ?: AppResult.Success(StartProgress.StillStarting(bookId))
    }

    /** [resumeAndAwait]'s book, started as [playAndReport] starts one: `null` when there is nothing to resume. */
    internal suspend fun resumeAndReport(within: Duration = HEADLESS_START_BOUND): AppResult<StartProgress?> =
        resumeWith { playAndReport(it, within) }

    /**
     * The book resuming would play, without touching the player: the loaded book, else the first book on Continue
     * Listening, or `null` when there is nothing to resume.
     */
    suspend fun resumeTarget(): AppResult<BookId?> {
        loadedBooks.loadedBookId()?.let { return AppResult.Success(it) }
        return homeRepository
            .getContinueListening(limit = 1)
            .map { books -> books.firstOrNull()?.let { BookId(it.bookId) } }
    }

    /** [play] the book resuming would play, or answer `null` when there is nothing to resume. */
    private suspend fun <T : Any> resumeWith(play: suspend (BookId) -> AppResult<T>): AppResult<T?> {
        val target =
            when (val resolved = resumeTarget()) {
                is AppResult.Failure -> return resolved
                is AppResult.Success -> resolved.data ?: return AppResult.Success(null)
            }
        return play(target)
    }

    /**
     * Begin [start], and answer what [answer] makes of it, given the state from before it; or `null` when that takes
     * longer than [within].
     */
    private suspend fun <T : Any> answerWithin(
        start: CallerStart,
        within: Duration,
        answer: suspend (before: PlayerSessionState) -> T,
    ): T? {
        val before = session.state.value
        session.playBookFor(start)
        return try {
            withTimeoutOrNull(within) { answer(before) }
        } finally {
            start.end()
        }
    }

    /** How [start] ends: with its book's outcome, or taken over, whichever comes first. */
    private suspend fun endingOf(
        start: CallerStart,
        before: PlayerSessionState,
    ): AppResult<StartEnding> =
        merge(
            flow { emit(session.state.startOutcome(start.bookId, before).map { StartEnding.Playing(it) }) },
            flow {
                start.awaitEnd()
                emit(AppResult.Success(StartEnding.TakenOver(start.bookId)))
            },
        ).first()

    /** Why [bookId] can't be started at all, asked before the player is touched, or null. */
    private suspend fun refusal(bookId: BookId): AppError? =
        when {
            bookRepository.getBookListItem(bookId.value) == null || isDeletedAndOver(bookId) -> {
                BookError.NotFound(debugInfo = "bookId=${bookId.value}")
            }

            bookId in inboxRepository.observeHeldBookIds().first() -> {
                BookError.HeldForReview(debugInfo = "bookId=${bookId.value}")
            }

            else -> {
                null
            }
        }

    /**
     * Whether [bookId] was deleted and may not play on. The loaded book may, downloaded and partway through: the player
     * decides that, and says so by giving the book up ([PlaybackError.NoLongerAvailable]) or keeping it.
     */
    private suspend fun isDeletedAndOver(bookId: BookId): Boolean {
        if (bookRepository.observeIsBookLive(bookId.value).first()) return false
        return loadedBooks.loadedBookId() != bookId || session.state.value.hasGivenUp(bookId)
    }
}

/** Whether the player still holds [bookId] only to say it has left the library. */
private fun PlayerSessionState.hasGivenUp(bookId: BookId): Boolean {
    val phase = (this as? PlayerSessionState.Loaded)?.takeIf { it.bookId == bookId }?.phase
    return phase is PlayerPhase.Unavailable && phase.reason is PlaybackError.NoLongerAvailable
}

/** How a start [PlaybackStarter.playAndAwait] waited for ended, when nothing went wrong with it. */
sealed interface StartEnding {
    /** The book that was to start. */
    val bookId: BookId

    /** Audio is moving. */
    data class Playing(
        override val bookId: BookId,
    ) : StartEnding

    /** The listener paused or closed the book before it played, or started another: there is nothing to tell them. */
    data class TakenOver(
        override val bookId: BookId,
    ) : StartEnding
}

/** How far a book [PlaybackStarter.playAndReport] started had got when its caller was answered. */
internal sealed interface StartProgress {
    /** The book started. */
    val bookId: BookId

    /** Audio is moving. */
    data class Playing(
        override val bookId: BookId,
    ) : StartProgress

    /** Still loading or buffering when the caller was answered; it plays once ready. */
    data class StillStarting(
        override val bookId: BookId,
    ) : StartProgress
}

/**
 * One caller's start of [bookId]. A plain class on purpose: its equality is its identity, so two callers' starts of
 * the same book are never equal, and a caller calls off only what it began, never a start the listener or another
 * caller made ([PlayerSession.abandonStart]).
 */
internal class CallerStart(
    val bookId: BookId,
) {
    private val ended = CompletableDeferred<Unit>()

    /** Whether nobody waits for this start any more: its caller was answered, or the listener took it over. */
    val hasEnded: Boolean get() = ended.isCompleted

    /** Nobody waits for this start any more. */
    fun end() {
        ended.complete(Unit)
    }

    /** Returns once the start is over. While its caller still waits, only the listener's taking it over ends it. */
    suspend fun awaitEnd() = ended.await()
}

/**
 * The one start a caller may still call off ([PlayerSession.abandonStart]): the last one [PlayerSession.playBookFor]
 * began, until the listener plays or pauses, which makes it theirs; the book is closed or unloaded, or the engine starts
 * a book itself, which leaves the caller nothing of its own; or the caller calls it off. Touched only on the player
 * scope.
 */
internal class CallerClaim {
    private var held: CallerStart? = null

    /** [start] began a book's start, so its caller may call it off. */
    fun claim(start: CallerStart) {
        held = start
    }

    /** The listener acted on the player, or the book went: whatever a caller began is not the caller's any more. */
    fun release() {
        held = null
    }

    /** Whether [start] is still its caller's to call off; answering true hands it back, so it is called off once. */
    fun takeBack(start: CallerStart): Boolean = (held == start).also { mine -> if (mine) held = null }
}

/**
 * The starts callers still wait to hear about, so each hears at once when the listener takes it over. Unlike
 * [CallerClaim], a start stays here when the listener plays its book too: it is then theirs to stop, but whether it
 * plays is still the answer. Touched only on the player scope.
 */
internal class AwaitedStarts {
    private val waiting = mutableSetOf<CallerStart>()

    /** A caller waits for [start] from here on. */
    fun add(start: CallerStart) {
        waiting.removeAll { it.hasEnded }
        waiting += start
    }

    /** [bookId] is being started, in place of any other book. */
    fun replacedBy(bookId: BookId) = endWhere { it.bookId != bookId }

    /** The listener paused [bookId]. */
    fun paused(bookId: BookId) = endWhere { it.bookId == bookId }

    /** The listener closed whatever was loaded. */
    fun closed() = endWhere { true }

    private fun endWhere(isOver: (CallerStart) -> Boolean) {
        waiting.filter(isOver).forEach(CallerStart::end)
        waiting.removeAll { it.hasEnded }
    }
}

/**
 * Whether a book in this phase is already on its way to audio, or there: a Play of it begins nothing new, so a caller's
 * Play of it claims nothing to call off ([PlayerSession.playBookFor]).
 */
internal val PlayerPhase.isUnderWay: Boolean
    get() =
        this == PlayerPhase.Preparing ||
            this == PlayerPhase.Buffering ||
            this == PlayerPhase.Reconnecting ||
            this == PlayerPhase.Playing ||
            this == PlayerPhase.SleepFading

/**
 * The first answer [bookId]'s start gives: playing (a sleep fade is still playing), or the failure it ended in. A
 * failure the session already showed before the start ([before]) is the last start's, so one counts only after the
 * state has moved on from it.
 */
internal suspend fun Flow<PlayerSessionState>.startOutcome(
    bookId: BookId,
    before: PlayerSessionState,
): AppResult<BookId> {
    var movedOn = false
    return mapNotNull { state ->
        if (state != before) movedOn = true
        val phase = (state as? PlayerSessionState.Loaded)?.takeIf { it.bookId == bookId }?.phase
        when {
            phase == PlayerPhase.Playing || phase == PlayerPhase.SleepFading -> AppResult.Success(bookId)
            !movedOn -> null
            phase is PlayerPhase.Failed -> AppResult.Failure(phase.error)
            phase is PlayerPhase.Unavailable -> AppResult.Failure(phase.reason)
            else -> null
        }
    }.first()
}
