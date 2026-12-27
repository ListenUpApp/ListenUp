package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What an assistant's call waits for before it is answered, in a process that may have started for that call alone,
 * with no screen ever shown: the sign-in decided and the book this device had loaded restored. The app's own screens
 * do each of these at launch; an assistant's call may be the only thing running when it arrives, so it asks for them
 * itself: the sign-in from the process's one [SignInDecision], bounded by that decision's wait, and the restore
 * bounded by [within]. Connecting the player for a call that plays is the platform's: Android's
 * assistant functions connect it for the call, while iOS's app connects its own.
 */
class AssistantReadiness(
    private val signIn: SignInDecision,
    private val session: PlayerSession,
    private val books: BookRepository,
    private val within: Duration = READINESS_BOUND,
) : AssistantSignIn {
    /**
     * The signed-in listener, once it is known who that is: deciding it now when nothing has yet. A lapsed session is
     * still the listener's, whose library is on this device. Answers [AuthError.SessionNotFound] when no one is signed
     * in, and [AuthError.CredentialsUnavailable], worth retrying, when the sign-in is still undecided once the
     * decision's wait runs out.
     */
    override suspend fun signedIn(): AppResult<UserId> =
        when (val decided = signIn.awaitDecided()) {
            is AuthState.Authenticated -> {
                AppResult.Success(decided.userId)
            }

            is AuthState.SessionLapsed -> {
                AppResult.Success(decided.userId)
            }

            is AuthState.Initializing,
            is AuthState.CheckingServer,
            -> {
                stillUndecided(decided)
            }

            is AuthState.NeedsLogin -> {
                if (decided.storedSignInUnreadable) stillUndecided(decided) else nobodySignedIn(decided)
            }

            is AuthState.NeedsServerUrl,
            is AuthState.NeedsSetup,
            is AuthState.PendingApproval,
            -> {
                nobodySignedIn(decided)
            }
        }

    private fun stillUndecided(state: AuthState): AppResult.Failure =
        AppResult.Failure(AuthError.CredentialsUnavailable(debugInfo = "sign-in still undecided: $state"))

    private fun nobodySignedIn(state: AuthState): AppResult.Failure =
        AppResult.Failure(AuthError.SessionNotFound(debugInfo = "auth state $state"))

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
            positionMs = session.positionMs.value,
        )
    }
}

/** How long an assistant's call waits for this device's loaded book to be restored. */
internal val READINESS_BOUND: Duration = 10.seconds

/**
 * The player as [AssistantReadiness.restoredPlayer] found it: the [loadedBook], if any, its [chapters], and its
 * [loadedTitle], null when nothing is loaded or this device has no title for the book. [positionMs] is its playhead.
 */
data class RestoredPlayer(
    val loadedBook: PlayerSessionState.Loaded?,
    val chapters: List<Chapter>,
    val loadedTitle: String?,
    val positionMs: Long = 0L,
)
