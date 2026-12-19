package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/**
 * Whether a Play the listener asked for is what stopped this book, with a cause Retry acts on: a failure shows (a failed
 * prepare, or a halt the listener has not dismissed), or a Play was refused because the book could not be reached. A
 * restore nobody played, a dismissed error or a pause reads the same in the player, but nothing was asked for there.
 */
internal fun PlayerSessionState.Loaded.isStoppedPlay(stage: SessionStage?): Boolean =
    retryableCause() != null && (phase is PlayerPhase.Failed || (stage as? SessionStage.Idle)?.refusedPlay == true)

/**
 * The failure or reason Retry acts on for this book, or null. Held, revoked and session-expired books are not retried:
 * their primary control leads elsewhere (Open Inbox, Close, Sign in).
 */
internal fun PlayerSessionState.Loaded.retryableCause(): AppError? {
    val cause = (phase as? PlayerPhase.Failed)?.error ?: (phase as? PlayerPhase.Unavailable)?.reason
    return cause?.takeUnless {
        it is BookError.HeldForReview || it is PlaybackError.NoLongerAvailable || it is AuthError.SessionExpired
    }
}

/**
 * The stage of a Play that could not start: [refused] when the book's unavailable reason already says why, so the book
 * reads as that reason and Retry can bring the Play back, or failed with [error].
 */
internal fun stageOfUnstartedPlay(
    bookId: BookId,
    error: AppError,
    refused: Boolean,
): SessionStage = if (refused) SessionStage.Idle(bookId, refusedPlay = true) else SessionStage.Failed(bookId, error)

/**
 * Where a refused Play of [refused] leaves the pending start: where that Play was to begin, so Retry and Play begin
 * there, unless the listener moved the book while it was preparing.
 */
internal fun PlaybackStart.orRefused(refused: PlaybackStart): PlaybackStart =
    if (this == PlaybackStart.Resume) refused else this

/** This stage with no refused Play left for Retry to bring back; any other stage is unchanged. */
internal fun SessionStage?.withoutRefusedPlay(): SessionStage? =
    if (this is SessionStage.Idle) SessionStage.Idle(bookId) else this

/**
 * A refused Play ([SessionStage.Idle.refusedPlay]) stands only while what refused it does ([unavailableReason]). Once
 * the book can be reached the player offers Play again, so a later outage is a new one, with nothing asked for behind it.
 */
internal suspend fun MutableStateFlow<SessionStage?>.forgetRefusedPlaysOnceReachable(
    unavailableReason: (BookId) -> Flow<AppError?>,
) {
    collectLatest { current ->
        if (current is SessionStage.Idle && current.refusedPlay) {
            unavailableReason(current.bookId).first { it == null }
            compareAndSet(current, current.withoutRefusedPlay())
        }
    }
}
