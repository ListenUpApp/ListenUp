package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

/**
 * Follows what the player does when nobody asked the app: a headset, the lock screen or a car reaches the player itself.
 * It can start a book ([followBook]), or play what the player still has after the listener's own choice came to nothing
 * ([followName]). Touched only on the player scope.
 *
 * @property takeOver this is the listener's start, so it takes over whatever a caller had begun.
 */
internal class SoundOutsideTheApp(
    private val parts: PlayingParts,
    private val engine: PlayerEngine,
    private val stage: MutableStateFlow<SessionStage?>,
    private val pendingStart: MutableStateFlow<PlaybackStart>,
    private val retries: PlayerRetry,
    private val errorBus: ErrorBus,
    private val loadedNow: () -> PlayerSessionState.Loaded?,
    private val takeOver: () -> Unit,
    private val onNewBook: (BookId) -> Unit,
) {
    /**
     * What went wrong with what is loaded, by the engine's word or, for a start that never settled, the session's. The
     * player's first sound clears both of those.
     */
    private var failure: AppError? = null

    /** What is loaded is the book the engine has. For the session's lifetime. */
    suspend fun followBook() {
        engine.loadedBookId.collect(::onEngineBook)
    }

    private fun onEngineBook(held: BookId?) {
        val current = stage.value
        when {
            current is SessionStage.Preparing -> {
                // The load in flight decides what is loaded; the engine's interim book must not interrupt it.
            }

            held == null -> {
                if (current is SessionStage.Engine) stage.value = SessionStage.Idle(current.bookId)
            }

            current == null || current.bookId != held -> {
                // The engine started this book itself: the listener's start, which a caller can't call off.
                startedItself(SessionStage.Engine(held))
                onNewBook(held)
            }

            current is SessionStage.Idle || current is SessionStage.Failed -> {
                // The engine started this book itself (a headset Play, Media3 resumption): it plays, so a failed
                // prepare's error no longer stands, and it is the listener's start, not a caller's.
                startedItself(SessionStage.Engine(held))
            }
        }
    }

    /** The listener has seen what was wrong and put it away, so what plays next isn't told of it again. */
    fun dismissed() {
        failure = null
    }

    private fun startedItself(started: SessionStage.Engine) {
        takeOver()
        stage.value = started
        pendingStart.value = PlaybackStart.Resume
    }

    /**
     * The choice gives way to what sounds, when that is something else of the same book. An ordinary book never has
     * another name than the one that was chosen, so nothing here touches it. For the session's lifetime.
     */
    suspend fun followName() =
        combine(
            flow = engine.phase,
            flow2 = stage,
            flow3 = engine.error,
            flow4 = engine.positionMs,
        ) { phase, stage, error, _ ->
            if (stage !is SessionStage.Engine) {
                failure = null
            } else {
                (error ?: stage.failure)?.let { failure = it }
            }
            stage?.takeIf { phase.isSounding }
        }.collect { sounding ->
            when (sounding) {
                // A load in flight decides what is loaded, and a book that is gone stays gone.
                null, is SessionStage.Preparing, is SessionStage.Gone -> Unit

                is SessionStage.Idle, is SessionStage.Failed, is SessionStage.Engine -> adopt(sounding)
            }
        }

    private fun adopt(sounding: SessionStage) {
        val bookId = sounding.bookId
        // The flow can be a moment behind: a load that has begun since decides.
        if (stage.value != sounding || engine.loadedBookId.value != bookId) return
        if (!isPlaceKnown(bookId)) return
        val lost = whyNotLoaded(sounding)
        failure = null
        if (!parts.giveWay(bookId)) return
        retries.takenBack()
        engine.clearError()
        startedItself(
            (sounding as? SessionStage.Engine)?.copy(halted = false, failure = null) ?: SessionStage.Engine(bookId),
        )
        // The bar said why until now, and from here on it shows what plays.
        lost?.let(errorBus::emit)
    }

    /**
     * Whether the engine tells the place of what sounds. Until the player's first word it can still tell where the audio
     * that never came would have started, and that may be past the end of the part that sounds, which would stop it.
     */
    private fun isPlaceKnown(bookId: BookId): Boolean {
        val part = parts.heldAs(bookId) ?: return true
        val playheadMs = engine.positionMs.value
        return !part.isBefore(playheadMs) && !part.isAtEnd(playheadMs)
    }

    private fun whyNotLoaded(sounding: SessionStage): AppError? =
        when (sounding) {
            is SessionStage.Failed -> sounding.error

            is SessionStage.Idle -> (loadedNow()?.phase as? PlayerPhase.Unavailable)?.reason

            // The player couldn't be reached, or never settled: the load is over, and nothing came of it.
            is SessionStage.Engine -> failure

            is SessionStage.Preparing, is SessionStage.Gone -> null
        }
}
