package com.calypsan.listenup.client.automotive

import androidx.media3.session.SessionError
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.localization.SystemStrings
import com.calypsan.listenup.client.playback.StartRefusal
import com.calypsan.listenup.client.presentation.error.localizedString

/**
 * This refusal as the non-fatal error a car or an assistant is sent, in the listener's language.
 *
 * Non-fatal, because the session goes on: the book that was loaded still is. The words are what the listener gets; the
 * code only tells the controller what kind of thing happened, so it is the public one closest to the cause.
 */
internal suspend fun StartRefusal.Tellable.toSessionError(strings: SystemStrings): SessionError =
    when (this) {
        // The query is the argument at fault, as an unknown id is where the browse tree answers BAD_VALUE.
        StartRefusal.NothingMatched -> SessionError(SessionError.ERROR_BAD_VALUE, strings.carNothingMatched)

        is StartRefusal.Failed -> SessionError(error.sessionErrorCode(), error.localizedString())
    }

private fun AppError.sessionErrorCode(): Int =
    when (this) {
        // A rule refused the book, and asking again changes nothing until an admin releases it.
        is BookError.HeldForReview -> SessionError.ERROR_PERMISSION_DENIED

        // What the browse tree's sign-in wall answers too: the cure is on the phone.
        is AuthError.SessionExpired -> SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED

        // A server that can't be reached or audio that isn't there, which is what IO, "file or network", is.
        is PlaybackError.OfflineNotDownloaded,
        is PlaybackError.ServerUnreachable,
        is PlaybackError.CouldNotStart,
        is TransportError,
        -> SessionError.ERROR_IO

        else -> SessionError.ERROR_UNKNOWN
    }
