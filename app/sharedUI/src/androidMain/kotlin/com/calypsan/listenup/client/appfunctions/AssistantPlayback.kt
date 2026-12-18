package com.calypsan.listenup.client.appfunctions

import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.assistant.AssistantDeadline
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantRequests
import com.calypsan.listenup.client.assistant.PlayerHold
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.core.BookId
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Who is signed in, once it is known ([AssistantReadiness.signedIn]); every assistant function that reads asks. */
internal fun interface AssistantSignIn {
    /** The signed-in listener, or why there is none. */
    suspend fun signedIn(): AppResult<UserId>
}

/** What `playAudiobook` and `resumeListening` start books with. */
internal interface AssistantStarter {
    /** Connect the player for one start ([AssistantReadiness.holdPlayer]). */
    suspend fun holdPlayer(): PlayerHold

    /** Start [bookId] and answer once it plays, waiting at most [within] ([PlaybackStarter.playAndAwait]). */
    suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<BookId>

    /** The book resuming would play ([PlaybackStarter.resumeTarget]). */
    suspend fun resumeTarget(): AppResult<BookId?>

    /** [bookId]'s title, or null when this device doesn't have the book. */
    suspend fun titleOf(bookId: BookId): String?
}

/** [AssistantStarter] over this device's [PlaybackStarter], with the player held through [readiness]. */
internal class SessionAssistantStarter(
    private val readiness: AssistantReadiness,
    private val starter: PlaybackStarter,
    private val library: AssistantLibrary,
) : AssistantStarter {
    override suspend fun holdPlayer(): PlayerHold = holdOnMainThread(readiness::holdPlayer)

    override suspend fun play(
        bookId: BookId,
        within: Duration,
    ): AppResult<BookId> = starter.playAndAwait(bookId, within)

    override suspend fun resumeTarget(): AppResult<BookId?> = starter.resumeTarget()

    override suspend fun titleOf(bookId: BookId): String? = library.titleOf(bookId)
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
    val hold =
        try {
            withContext(Dispatchers.Main.immediate) { acquire().also(taken::set) }
        } catch (e: CancellationException) {
            taken.get()?.let { main.post(it::release) }
            throw e
        }
    return PlayerHold { main.post(hold::release) }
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
        val _ = signedIn(deadline).valueForAssistant()
        val started = holdingPlayer(deadline) { starter.play(book, deadline.left) }
        return audiobookPlaybackAnswer(bookId, started) { openListenUp(bookId) }
    }

    /** Resume the listener's current book, answered as [listeningResumptionAnswer] answers. */
    suspend fun resumeListening(openListenUp: (BookId) -> PendingIntent): ListeningResumption {
        val deadline = AssistantDeadline(timeSource)
        val _ = signedIn(deadline).valueForAssistant()
        return holdingPlayer(deadline) {
            listeningResumptionAnswer(
                target = starter.resumeTarget(),
                start = { book -> starter.play(book, deadline.left) },
                titleOf = starter::titleOf,
                openListenUp = openListenUp,
            )
        }
    }

    private suspend fun signedIn(deadline: AssistantDeadline): AppResult<UserId> =
        withTimeoutOrNull(deadline.left) { signIn.signedIn() }
            ?: AppResult.Failure(AuthError.CredentialsUnavailable(debugInfo = "sign-in undecided when the call's time ran out"))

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
