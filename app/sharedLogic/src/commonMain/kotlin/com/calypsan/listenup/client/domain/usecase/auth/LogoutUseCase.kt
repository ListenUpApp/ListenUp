package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.LibraryResetHelper
import com.calypsan.listenup.client.domain.repository.ProfilePinRepository
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.playback.PlaybackStateProvider
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/** How long the server may take to end the session. Someone is waiting to be signed out, whether it answers or not. */
private val REVOKE_TIMEOUT = 3.seconds

/**
 * Logout flow — the single sign-out choke point every call site (shell nav, desktop nav,
 * Settings) routes through, so no path can partially clean up and leave stale state behind.
 *
 * Server-side session revocation is best-effort — if it fails (network
 * down, expired token) or takes longer than a few seconds, local state still clears. The session then stays in the
 * server's list until it expires or is signed out from another device, but its tokens are gone from this one. Nothing
 * asks again later: that would mean keeping those tokens.
 *
 * Local-only logout is the path for "you're already offline / your token's already dead;
 * just stop pretending to be logged in."
 *
 * Server's `AuthServiceAuthed.logout()` reads the session id from the
 * bearer JWT, so the client doesn't pass one explicitly.
 */
open class LogoutUseCase(
    private val authRepository: AuthRepository,
    private val authSession: AuthSession,
    private val userRepository: UserRepository,
    private val syncRepository: SyncRepository,
    private val rpcCacheInvalidator: RpcCacheInvalidator,
    private val libraryResetHelper: LibraryResetHelper,
    private val playbackStateProvider: PlaybackStateProvider,
    private val assistantAccess: AssistantAccessPreference,
    private val profilePin: ProfilePinRepository,
    private val playerSession: PlayerSession? = null,
    private val sendHeldFinish: suspend () -> Unit = {},
    /** Returns once nothing plays any more, where [playbackStateProvider] only asks for that, and the end of what they heard has been sent. */
    private val stopPlayback: suspend () -> Unit = {},
    /** Returns once the player's last saves have landed, or been given up. */
    private val settleSaves: suspend () -> Unit = {},
) {
    open suspend operator fun invoke() {
        // While this is still their session: what they marked as finished is theirs, and so is what they heard last.
        sendWhatTheyMarked()
        // A stream must not go on asking with a session that has ended.
        goingOnWithout("the end of what they heard", stopPlayback)
        if (mayBeSignedIn()) revokeSession()

        clearLocalState()
        logger.info { "Local logout completed" }
    }

    /** Its call is over when this returns, answered or not, so none is left to meet the next person's session. */
    private suspend fun revokeSession() {
        val answer = withTimeoutOrNull(REVOKE_TIMEOUT) { authRepository.logout() }
        if (answer == null) logger.warn { "The server didn't end the session in time (continuing with local logout)" }
        answer?.onFailure { error ->
            logger.warn { "Server-side logout failed (continuing with local logout): $error" }
        }
    }

    /**
     * A token that can't be read right now is still one the server should revoke, and no reason to stay signed in.
     * It asks for the refresh token because that read reports an outage on every platform, where Android's
     * [AuthSession.isAuthenticated] answers "no".
     */
    private suspend fun mayBeSignedIn(): Boolean =
        try {
            authSession.getRefreshToken() != null
        } catch (e: SecureStorageUnavailableException) {
            logger.warn(e) { "Signing out while the stored sign-in is unreadable" }
            true
        }

    open suspend fun logoutLocally() {
        sendWhatTheyMarked()
        clearLocalState()
        logger.info { "Local-only logout completed" }
    }

    /**
     * Stop real-time sync first — otherwise the engine keeps reconnecting against the
     * now-unauthenticated endpoint (and could apply an in-flight firehose frame or drain an
     * outbox op after the rest of this sequence has already torn down) — then clear
     * every other piece of local state.
     *
     * Once begun it goes on to its end, even if whoever asked goes away with the library it empties. Stopped halfway
     * it would leave them in an empty library, without their sign-in and with no way to the sign-in page.
     */
    private suspend fun clearLocalState() =
        withContext(NonCancellable) {
            // 1. Stop the engine first: no drains or firehose applies may run while the rest of
            // this sequence tears down underneath them.
            syncRepository.disconnect()
            // 2. Drop every cached principal-bound RPC proxy / HttpClient so a re-login as a
            // different user in the same process can't reuse the previous session's socket.
            rpcCacheInvalidator.invalidateAll()
            playbackStateProvider.clearPlayback()
            // Close the loaded book: it stops the engine, cancels a sleep timer so none outlives the session, and
            // clears the device-local key.
            playerSession?.signOut()
            turnAssistantsOff()
            // The next person to sign in here has their own PIN, or none. A lapsed session never comes this way and keeps it.
            profilePin.forgetOnThisDevice()
            // What the player was still saving goes with the library. Landing later, it would be the next person's.
            settleSaves()
            // 3. Clear library data, including any still-queued pending operations — a
            // signed-out user's unsent edits are deliberately discarded, not carried into
            // the next login (same or different user starts with a clean slate).
            libraryResetHelper.clearLibraryData(discardPendingOperations = true)
            // 4. Tokens die after the data they'd otherwise let a stray request re-fetch. One that storage won't
            // delete is reported once the rest is done; the next sign-in deletes or replaces it.
            try {
                authSession.clearAuthTokens()
            } finally {
                // 5. Sweep again, now that no token remains to open a connection with. Step 2 force-closes
                // work in flight, and an idempotent read it closed retries at once on a FRESH connection —
                // opened, until step 4, on this user's token. Nothing sweeps at login, so that connection
                // would become the channel's live one and serve the next user. Anything opened from here on
                // carries no identity.
                rpcCacheInvalidator.invalidateAll()
                // 6. Finally drop the cached user rows themselves.
                userRepository.clearUsers()
            }
        }

    /** Whatever goes wrong with it is logged: it must not keep anyone from signing out. */
    private suspend fun sendWhatTheyMarked() = goingOnWithout("a finish that was still held", sendHeldFinish)

    private suspend fun goingOnWithout(
        what: String,
        send: suspend () -> Unit,
    ) {
        try {
            send()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Could not send $what at sign-out" }
        }
    }

    /**
     * The listener signing out let assistants in, not whoever signs in next, so the switch goes off. A
     * write that fails is logged rather than stopping the sign-out: the functions are off anyway with nobody signed in.
     */
    private suspend fun turnAssistantsOff() {
        try {
            assistantAccess.setAssistantAccessEnabled(false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Could not turn assistant access off at sign-out" }
        }
    }
}
