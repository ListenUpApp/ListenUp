package com.calypsan.listenup.client.appfunctions

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.shortcuts.playBookIntent
import com.calypsan.listenup.core.BookId

/**
 * The answer `playAudiobook` gives for [result], [bookId]'s start.
 *
 * Only a start the system refused from the background, or one too slow to answer in time, opens ListenUp to play it
 * there ([openListenUp]): in the app the same start can succeed. A book that isn't there or is held for review is
 * the caller's mistake to report, and any other failure would fail in the app too, so those throw with the reason.
 */
internal fun audiobookPlaybackAnswer(
    bookId: String,
    result: AppResult<BookId>,
    openListenUp: () -> PendingIntent,
): AudiobookPlayback =
    when (result) {
        is AppResult.Success -> {
            AudiobookPlayback(bookId = bookId, isPlaying = true, openListenUpToPlay = null)
        }

        is AppResult.Failure -> {
            when (val error = result.error) {
                is PlaybackError.CouldNotStart,
                is PlaybackError.BlockedInBackground,
                -> AudiobookPlayback(bookId = bookId, isPlaying = false, openListenUpToPlay = openListenUp())

                is BookError.NotFound -> throw AppFunctionElementNotFoundException("No audiobook has the ID $bookId.")

                is BookError.HeldForReview -> throw AppFunctionInvalidArgumentException(error.message)

                else -> throw AppFunctionAppUnknownException(error.message)
            }
        }
    }

/**
 * Opens ListenUp and plays [bookId] there. Each book's intent is its own ([Intent.setIdentifier]): the
 * system matches pending intents by their intent, so without it a fallback for one book would be overwritten by the
 * next book's and play that one instead.
 */
internal fun openListenUpToPlay(
    context: Context,
    bookId: String,
): PendingIntent =
    PendingIntent.getActivity(
        context,
        0,
        playBookIntent(context, bookId).setIdentifier("play-book:$bookId"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
