package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.playback.PlaybackController
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What an assistant's call waits for before it is answered, in a process that may have started for that call alone,
 * with no screen ever shown: the sign-in decided, the book this device had loaded restored, and the player connected.
 * The app's own screens do each of these at launch; an assistant's call is the only thing running when it arrives, so
 * it asks for them itself, each bounded by [within].
 */
class AssistantReadiness(
    private val auth: AuthSession,
    private val session: PlayerSession,
    private val controller: PlaybackController,
    private val books: BookRepository,
    private val within: Duration = READINESS_BOUND,
) {
    private val deciding = Mutex()

    /**
     * The signed-in listener, once it is known who that is: deciding it now when nothing has yet. A lapsed session is
     * still the listener's, whose library is on this device. Answers [AuthError.SessionNotFound] when no one is signed
     * in, and [AuthError.CredentialsUnavailable], worth retrying, when the sign-in can't be read within [within].
     */
    suspend fun signedIn(): AppResult<UserId> {
        val decided =
            withTimeoutOrNull(within) {
                deciding.withLock {
                    if (auth.authState.value is AuthState.Initializing) auth.initializeAuthState()
                }
                auth.authState.first { it !is AuthState.Initializing && it !is AuthState.CheckingServer }
            } ?: return AppResult.Failure(
                AuthError.CredentialsUnavailable(debugInfo = "sign-in still undecided after $within"),
            )
        return when (decided) {
            is AuthState.Authenticated -> {
                AppResult.Success(decided.userId)
            }

            is AuthState.SessionLapsed -> {
                AppResult.Success(decided.userId)
            }

            is AuthState.Initializing,
            is AuthState.CheckingServer,
            is AuthState.NeedsServerUrl,
            is AuthState.NeedsSetup,
            is AuthState.NeedsLogin,
            is AuthState.PendingApproval,
            -> {
                AppResult.Failure(AuthError.SessionNotFound(debugInfo = "auth state $decided"))
            }
        }
    }

    /**
     * The player as an assistant may act on it: the loaded book once this device's is restored (or whatever the
     * player holds after [within]), and that book's chapters: the prepared ones while the player holds the book, and
     * the library's before it is prepared or while the player has yet to publish what it prepared.
     */
    suspend fun restoredPlayer(): RestoredPlayer {
        val state = withTimeoutOrNull(within) { session.state.first { it !is PlayerSessionState.Restoring } }
        val loaded = (state ?: session.state.value) as? PlayerSessionState.Loaded ?: return RestoredPlayer(null, [])
        // The player publishes the chapters it prepared a moment after it takes the book up; until then, the library's.
        val prepared = if (loaded.isEngineBound) session.chapters.value else []
        return RestoredPlayer(loaded, prepared.ifEmpty { books.getChapters(loaded.bookId.value) })
    }

    /**
     * Connect the player for one call that plays, and wait for the restore it plays on: nothing else connects it in a
     * process started for the call. The caller releases the hold when its call is answered; a call cancelled while
     * the player restores releases it here.
     */
    suspend fun holdPlayer(): PlayerHold {
        controller.acquire()
        val hold = ControllerHold(controller)
        var restored = false
        try {
            withTimeoutOrNull(within) { session.state.first { it !is PlayerSessionState.Restoring } }
            restored = true
        } finally {
            if (!restored) hold.release()
        }
        return hold
    }

    private companion object {
        /** Long enough for a sign-in read through every secure-storage retry (about 5 s at worst). */
        val READINESS_BOUND = 10.seconds
    }
}

/** The player as [AssistantReadiness.restoredPlayer] found it: the [loadedBook], if any, and its [chapters]. */
data class RestoredPlayer(
    val loadedBook: PlayerSessionState.Loaded?,
    val chapters: List<Chapter>,
)

/** One call's hold on the connected player ([AssistantReadiness.holdPlayer]). */
fun interface PlayerHold {
    /** Let go of the player. Only the first release counts. */
    fun release()
}

@OptIn(ExperimentalAtomicApi::class)
private class ControllerHold(
    private val controller: PlaybackController,
) : PlayerHold {
    private val released = AtomicBoolean(false)

    override fun release() {
        if (released.compareAndSet(expectedValue = false, newValue = true)) controller.releasePlayer()
    }
}
