package com.calypsan.listenup.client.appfunctions

import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantRequests
import com.calypsan.listenup.client.assistant.PlayerHold
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.core.BookId
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Who is signed in, once it is known ([AssistantReadiness.signedIn]); every assistant function that reads asks. */
internal fun interface AssistantSignIn {
    /** The signed-in listener, or why there is none. */
    suspend fun signedIn(): AppResult<UserId>
}

/** What `playAudiobook` and `resumeListening` start books with. */
internal interface AssistantStarter {
    /** Connect the player for one start ([AssistantReadiness.holdPlayer]). */
    suspend fun holdPlayer(): PlayerHold

    /** Start [bookId] and answer once it plays ([PlaybackStarter.playAndAwait]). */
    suspend fun play(bookId: BookId): AppResult<BookId>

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

    override suspend fun play(bookId: BookId): AppResult<BookId> = starter.playAndAwait(bookId)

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
 * as long as the start it waits on; the answer, success or not, lets go.
 */
internal class AssistantPlayback(
    private val signIn: AssistantSignIn,
    private val starter: AssistantStarter,
) {
    /** Play [bookId], answered as [audiobookPlaybackAnswer] answers; [openListenUp] plays it in the app instead. */
    suspend fun playAudiobook(
        bookId: String,
        openListenUp: (String) -> PendingIntent,
    ): AudiobookPlayback {
        val book = AssistantRequests.bookId(bookId).valueForAssistant()
        val _ = signIn.signedIn().valueForAssistant()
        val started = holdingPlayer { starter.play(book) }
        return audiobookPlaybackAnswer(bookId, started) { openListenUp(bookId) }
    }

    /** Resume the listener's current book, answered as [listeningResumptionAnswer] answers. */
    suspend fun resumeListening(openListenUp: (BookId) -> PendingIntent): ListeningResumption {
        val _ = signIn.signedIn().valueForAssistant()
        return holdingPlayer {
            listeningResumptionAnswer(
                target = starter.resumeTarget(),
                start = starter::play,
                titleOf = starter::titleOf,
                openListenUp = openListenUp,
            )
        }
    }

    private suspend fun <T> holdingPlayer(block: suspend () -> T): T {
        val hold = starter.holdPlayer()
        try {
            return block()
        } finally {
            hold.release()
        }
    }
}
