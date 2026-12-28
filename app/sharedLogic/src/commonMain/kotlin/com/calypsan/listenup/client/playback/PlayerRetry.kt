package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.core.endsWithin
import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.core.BookId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** How long one Retry waits for its probe to bring the server back before it gives up on loading once more. */
internal val RETRY_HEAL_BOUND: Duration = 15.seconds

/**
 * [PlayerSession]'s Retry, the bar's and Book Detail's, and the one fact it works from: the Play the listener asked for
 * and has not been given ([ListenerAsk]). It stands from the tap until audio answers it or the listener takes it back,
 * and only Retry reads it. [load] prepares a book and plays it, inside the caller's tap. Touched only on the player scope.
 */
internal class PlayerRetry(
    private val stage: StateFlow<SessionStage?>,
    private val serverReachability: ServerReachability,
    private val scope: CoroutineScope,
    private val unavailableReason: (BookId) -> Flow<AppError?>,
    private val load: (BookId, PlaybackStart) -> Unit,
) {
    /** The last Retry's wait for the server, which loads [ask] once more when it is back. */
    private var healing: Job? = null

    /** Every change of it ends the wait that was for the one before. */
    private var ask: ListenerAsk? = null
        set(value) {
            healing?.cancel()
            field = value
        }

    /**
     * The book whose listen a failure broke off, until it plays or is paused again. Dismissing the error takes the ask
     * back but not this: the Play after it goes on with that listen.
     */
    var brokenOff: BookId? = null
        private set

    init {
        scope.launch { forgetOnceReachable() }
    }

    /** The listener played [bookId] from [start]: the saved place, or one they picked. */
    fun asked(
        bookId: BookId,
        start: PlaybackStart,
    ) {
        ask = ListenerAsk(bookId, start)
    }

    /** The listener played the book already preparing: the start is theirs now, whoever began it. */
    fun askedAgain(bookId: BookId) {
        if (ask == null) asked(bookId, PlaybackStart.Resume)
    }

    /** Whether starting [bookId] again goes on with a listen, rather than beginning a new one. */
    fun goesOn(bookId: BookId): Boolean = brokenOff == bookId || askFor(bookId)?.run { start.goesOn } == true

    /** The listener took the ask back, or someone else's start replaced it. */
    fun takenBack() {
        ask = null
    }

    /** The book starts anew: there is no listen left to go on with. */
    fun listenOver() {
        brokenOff = null
    }

    /**
     * The book was closed, or paused on its way to audio: nothing is asked for, and a listen a failure broke off is over.
     */
    fun letGo() {
        takenBack()
        listenOver()
    }

    /** The listener pressed play/pause on [loaded], which a Play would start from [pending]. */
    fun playPaused(
        loaded: PlayerSessionState.Loaded,
        pending: PlaybackStart,
    ) {
        when (loaded.phase) {
            PlayerPhase.Paused, PlayerPhase.Restored, PlayerPhase.Finished -> asked(loaded.bookId, pending)

            PlayerPhase.Buffering, PlayerPhase.Reconnecting -> letGo()

            // A pause of these shows as Paused, which takes the ask back.
            PlayerPhase.Playing, PlayerPhase.SleepFading -> Unit

            // Nothing new is asked for: the press does nothing, or is a Retry.
            PlayerPhase.Preparing, is PlayerPhase.Failed, is PlayerPhase.Unavailable -> Unit
        }
    }

    /**
     * The listener moved [loaded] to [start]: where they now want a book that is on its way to audio, or that a move
     * plays again (a finished one). On a stopped book it takes the ask back: Play starts it there.
     */
    fun movedTo(
        loaded: PlayerSessionState.Loaded,
        start: PlaybackStart,
    ) {
        val plays = loaded.phase is PlayerPhase.Finished || (ask != null && !stage.value.isStopped())
        ask = if (plays) ListenerAsk(loaded.bookId, start) else null
    }

    fun failed(cause: AppError) {
        if (!cause.canBeRetried()) ask = null
    }

    /** [bound], the engine's book, has a new phase. A failure that stopped a listen leaves the rest of it asked for. */
    fun phaseChanged(
        bound: PlayerSessionState.Loaded,
        wasListening: Boolean,
    ) {
        when (val phase = bound.phase) {
            PlayerPhase.Playing, PlayerPhase.SleepFading -> {
                ask = null
                brokenOff = null
            }

            PlayerPhase.Paused -> {
                ask = null
                // A dismissed error reads as Paused too. Only a pause of a book the engine still plays ends the listen.
                if (!stage.value.isStopped()) brokenOff = null
            }

            is PlayerPhase.Failed -> {
                if (wasListening) {
                    asked(bound.bookId, PlaybackStart.GoOn)
                    brokenOff = bound.bookId
                }
                failed(phase.error)
            }

            PlayerPhase.Restored, PlayerPhase.Preparing, PlayerPhase.Buffering, PlayerPhase.Reconnecting,
            PlayerPhase.Finished, is PlayerPhase.Unavailable,
            -> {}
        }
    }

    /**
     * The bar's Retry on [loaded]: again from [start], where the bar shows it, or else where the listener asked for it.
     * With nothing asked for any more, it is a Play, from [startOnPlay].
     */
    fun fromBar(
        loaded: PlayerSessionState.Loaded,
        start: PlaybackStart,
        startOnPlay: PlaybackStart,
    ) {
        val cause =
            (loaded.phase as? PlayerPhase.Failed)?.error ?: (loaded.phase as? PlayerPhase.Unavailable)?.reason
        // The phase lags a Retry made in this same tick: its load is already on its way.
        if (cause == null || !cause.canBeRetried() || stage.value is SessionStage.Preparing) return
        val picked = startOnPlay.takeIf { it is PlaybackStart.At || it is PlaybackStart.Moved }
        val asked = ListenerAsk(loaded.bookId, picked ?: askFor(loaded.bookId)?.start ?: startOnPlay)
        val from = start.takeUnless { it == PlaybackStart.Resume } ?: asked.start
        again(asked, from, probe = cause.isCurableByNetwork())
    }

    /** [LoadedBookRetry.retryServerFor]. */
    fun fromPage(bookId: BookId) {
        val asked = askFor(bookId)?.takeIf { stage.value.isStopped() }
        if (asked == null) {
            scope.launch { serverReachability.retry() }
        } else {
            again(asked, asked.start, probe = true)
        }
    }

    /**
     * Load now, and [probe] the server. The load can lose that race (the server is at another address, or still
     * starting), so when the network is what failed it and the server is back within [RETRY_HEAL_BOUND], it loads once
     * more, unless the listener took [asked] back meanwhile. That load starts where [asked] says, not [from]: the saved
     * place may have moved on another device.
     */
    private fun again(
        asked: ListenerAsk,
        from: PlaybackStart,
        probe: Boolean,
    ) {
        ask = asked
        load(asked.bookId, from)
        if (!probe) return
        val probing = scope.launch { serverReachability.retry() }
        healing =
            scope.launch {
                val _ =
                    endsWithin(RETRY_HEAL_BOUND) {
                        val failure = (stage.first { it !is SessionStage.Preparing } as? SessionStage.Failed)?.error
                        if (failure?.isCurableByNetwork() == false) return@endsWithin
                        // With no outage known, only the probe's end says the server was asked again.
                        if (failure != null) probing.join()
                        unavailableReason(asked.bookId).first { it == null }
                        val isStillLoaded = stage.value?.bookId == asked.bookId
                        if (isStillLoaded && stage.value.isStopped()) load(asked.bookId, asked.start)
                    }
            }
    }

    /**
     * Forget a refused ask once its book can be reached again: the player offers Play itself then, and a later outage is a
     * new one. A book that failed or halted goes on showing its error and Retry, so its ask stands. A Retry still waiting
     * on its probe answers the ask instead.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun forgetOnceReachable() {
        stage
            .map { it?.bookId }
            .distinctUntilChanged()
            .flatMapLatest { id -> if (id == null) emptyFlow() else unavailableReason(id).dropWhile { it == null } }
            .filter { it == null }
            .resubscribeOnFailure("retry.forgetOnceReachable")
            .collect { if (stage.value is SessionStage.Idle && healing?.isActive != true) ask = null }
    }

    private fun askFor(bookId: BookId): ListenerAsk? = ask?.takeIf { it.bookId == bookId }
}

/**
 * One Play the listener asked for: of [bookId], from [start], which is the saved place or one they picked (a chapter tap,
 * a move), never one the player worked out.
 */
private data class ListenerAsk(
    val bookId: BookId,
    val start: PlaybackStart,
)

/** Whether this stage's book is stopped, with nothing on its way to audio. */
private fun SessionStage?.isStopped(): Boolean =
    this is SessionStage.Idle || this is SessionStage.Failed || (this is SessionStage.Engine && halted)

/** Held, revoked and session-expired books lead elsewhere (Open Inbox, Close, Sign in). */
private fun AppError.canBeRetried(): Boolean =
    this !is BookError.HeldForReview && this !is PlaybackError.NoLongerAvailable && this !is AuthError.SessionExpired
