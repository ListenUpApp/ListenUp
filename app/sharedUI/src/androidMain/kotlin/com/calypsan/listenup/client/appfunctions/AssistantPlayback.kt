package com.calypsan.listenup.client.appfunctions

import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.flatMap
import com.calypsan.listenup.client.assistant.AssistantDeadline
import com.calypsan.listenup.client.assistant.AssistantPlayerConnection
import com.calypsan.listenup.client.assistant.AssistantRequests
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.assistant.PlayedName
import com.calypsan.listenup.client.assistant.PlayerHold
import com.calypsan.listenup.client.assistant.signedInWithin
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.StartEnding
import com.calypsan.listenup.core.BookId
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What `playAudiobook` and `resumeListening` start books with. */
internal interface AssistantStarter {
    /** Connect the player for one start ([AssistantPlayerConnection.hold]). */
    suspend fun holdPlayer(): PlayerHold

    /** Start [bookId] and answer once it plays, waiting at most [within] ([PlaybackStarter.playAndAwait]). */
    suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<BookId>

    /** The book resuming would play ([PlaybackStarter.resumeTarget]). */
    suspend fun resumeTarget(): AppResult<BookId?>

    /** What [bookId] goes by ([PlayedName]), or null when this device doesn't have the book. */
    suspend fun titleOf(bookId: BookId): String?
}

/**
 * [AssistantStarter] over this device's [PlaybackStarter], with the player held through [connection]. [nameOf] is
 * [PlayedName.of].
 */
internal class SessionAssistantStarter(
    private val connection: AssistantPlayerConnection,
    private val starter: PlaybackStarter,
    private val nameOf: suspend (BookId) -> String?,
) : AssistantStarter {
    override suspend fun holdPlayer(): PlayerHold = holdOnMainThread(connection::hold)

    override suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<BookId> =
        starter.playAndAwait(bookId, within).flatMap { ending ->
            when (ending) {
                is StartEnding.Playing -> {
                    AppResult.Success(ending.bookId)
                }

                // The assistant waits for a yes or a no, and the book it asked for isn't playing.
                is StartEnding.TakenOver -> {
                    AppResult.Failure(PlaybackError.CouldNotStart(debugInfo = "the listener took over ${bookId.value}"))
                }
            }
        }

    override suspend fun resumeTarget(): AppResult<BookId?> = starter.resumeTarget()

    override suspend fun titleOf(bookId: BookId): String? = nameOf(bookId)
}

/**
 * A hold [acquire] takes on the main thread, let go there: an assistant's call runs on the function service's worker
 * thread, and Media3's controller is touched only on the thread it was built for. A call cancelled after the hold is
 * taken but before it is handed back (`withContext` drops a finished block's result for a cancelled caller) lets go of
 * it here, so no hold outlives its call.
 */
internal suspend fun holdOnMainThread(acquire: suspend () -> PlayerHold): PlayerHold {
    val main = Handler(Looper.getMainLooper())
    val taken = AtomicReference<PlayerHold?>(null)
    var handedBack = false
    try {
        val hold = withContext(Dispatchers.Main.immediate) { acquire().also(taken::set) }
        handedBack = true
        return PlayerHold { main.post(hold::release) }
    } finally {
        if (!handedBack) taken.get()?.let { main.post(it::release) }
    }
}

/**
 * The assistant functions that start a book: `playAudiobook` and `resumeListening`. The call may be the only thing
 * running in a process started for it, so each decides the sign-in first and holds the connected player for exactly
 * as long as the start it waits on; the answer, success or not, lets go. Every wait shares one [AssistantDeadline],
 * so the answer, the fallback of opening ListenUp included, arrives while the assistant still listens.
 */
internal class AssistantPlayback(
    private val signIn: AssistantSignIn,
    private val starter: AssistantStarter,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    /** Play [bookId], answered as [audiobookPlaybackAnswer] answers; [openListenUp] plays it in the app instead. */
    suspend fun playAudiobook(
        bookId: String,
        openListenUp: (String) -> PendingIntent,
    ): AudiobookPlayback {
        val deadline = AssistantDeadline(timeSource)
        val book = AssistantRequests.bookId(bookId).valueForAssistant()
        val _ = signIn.signedInWithin(deadline).valueForAssistant()
        val started = holdingPlayer(deadline) { starter.play(book, deadline.left) }
        return audiobookPlaybackAnswer(bookId, started) { openListenUp(bookId) }
    }

    /** Resume the listener's current book, answered as [listeningResumptionAnswer] answers. */
    suspend fun resumeListening(openListenUp: (BookId) -> PendingIntent): ListeningResumption {
        val deadline = AssistantDeadline(timeSource)
        val _ = signIn.signedInWithin(deadline).valueForAssistant()
        return holdingPlayer(deadline) {
            listeningResumptionAnswer(
                target = starter.resumeTarget(),
                start = { book -> starter.play(book, deadline.left) },
                titleOf = starter::titleOf,
                openListenUp = openListenUp,
            )
        }
    }

    /**
     * Run [block] holding the player. A hold not taken before the [deadline] passes is given up, and [block] runs
     * without one: its start, with no time left, begins nothing and answers that the book could not start.
     */
    private suspend fun <T> holdingPlayer(
        deadline: AssistantDeadline,
        block: suspend () -> T,
    ): T {
        val hold = withTimeoutOrNull(deadline.left) { starter.holdPlayer() }
        try {
            return block()
        } finally {
            hold?.release()
        }
    }
}
