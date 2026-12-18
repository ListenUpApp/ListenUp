package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What an assistant's call waits for before it is answered, in a process that may have started for that call alone,
 * with no screen ever shown: the sign-in decided and the book this device had loaded restored. The app's own screens
 * do each of these at launch; an assistant's call may be the only thing running when it arrives, so it asks for them
 * itself, each bounded by [within]. Connecting the player for a call that plays is the platform's: Android's
 * assistant functions connect it for the call, while iOS's app connects its own.
 */
class AssistantReadiness(
    private val auth: AuthSession,
    private val session: PlayerSession,
    private val books: BookRepository,
    private val within: Duration = READINESS_BOUND,
) : AssistantSignIn {
    private val deciding = Mutex()

    /**
     * The signed-in listener, once it is known who that is: deciding it now when nothing has yet. A lapsed session is
     * still the listener's, whose library is on this device. Answers [AuthError.SessionNotFound] when no one is signed
     * in, and [AuthError.CredentialsUnavailable], worth retrying, when the sign-in can't be read within [within].
     */
    override suspend fun signedIn(): AppResult<UserId> {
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
     * player holds after [within]), its title, and its chapters: the prepared ones while the player holds the book,
     * and the library's before it is prepared or while the player has yet to publish what it prepared. After a
     * restart the restored book is the latest one in progress, which the listener may not have opened on this device.
     */
    suspend fun restoredPlayer(): RestoredPlayer {
        val state = withTimeoutOrNull(within) { session.state.first { it !is PlayerSessionState.Restoring } }
        val loaded =
            (state ?: session.state.value) as? PlayerSessionState.Loaded ?: return RestoredPlayer(null, [], null)
        // The player publishes the chapters it prepared a moment after it takes the book up; until then, the library's.
        val prepared = if (loaded.isEngineBound) session.chapters.value else []
        return RestoredPlayer(
            loadedBook = loaded,
            chapters = prepared.ifEmpty { books.getChapters(loaded.bookId.value) },
            loadedTitle = books.getBookListItem(loaded.bookId.value)?.title,
        )
    }
}

/**
 * How long an assistant's call waits for each thing it needs: long enough for a sign-in read through every
 * secure-storage retry (about 5 s at worst).
 */
internal val READINESS_BOUND: Duration = 10.seconds

/**
 * The player as [AssistantReadiness.restoredPlayer] found it: the [loadedBook], if any, its [chapters], and its
 * [loadedTitle], null when nothing is loaded or this device has no title for the book.
 */
data class RestoredPlayer(
    val loadedBook: PlayerSessionState.Loaded?,
    val chapters: List<Chapter>,
    val loadedTitle: String?,
)
