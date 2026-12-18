package com.calypsan.listenup.client.appfunctions

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.shortcuts.playBookIntent
import com.calypsan.listenup.core.BookId

/**
 * The answer `playAudiobook` gives for [result], [bookId]'s start.
 *
 * Only a start the system refused from the background, or one too slow to answer in time, opens ListenUp to play it
 * there ([openListenUp]): in the app the same start can succeed. A book that isn't there or is held for review is
 * the caller's mistake to report, and any other failure would fail in the app too, so those throw with the reason
 * ([toAppFunctionException]).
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

                else -> throw error.toAppFunctionException()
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

/**
 * The answer `resumeListening` gives: [target], the book resuming plays (null when there is nothing to resume, which
 * is an answer, not an error), started by [start] and answered as `playAudiobook` answers ([audiobookPlaybackAnswer]),
 * with its title from [titleOf]. A failure to find the target is told through [toAppFunctionException].
 */
internal suspend fun listeningResumptionAnswer(
    target: AppResult<BookId?>,
    start: suspend (BookId) -> AppResult<BookId>,
    titleOf: suspend (BookId) -> String?,
    openListenUp: (BookId) -> PendingIntent,
): ListeningResumption {
    val bookId =
        target.valueForAssistant()
            ?: return ListeningResumption(bookId = null, bookTitle = null, isPlaying = false, openListenUpToPlay = null)
    val playback = audiobookPlaybackAnswer(bookId.value, start(bookId)) { openListenUp(bookId) }
    return ListeningResumption(
        bookId = bookId.value,
        bookTitle = titleOf(bookId),
        isPlaying = playback.isPlaying,
        openListenUpToPlay = playback.openListenUpToPlay,
    )
}
