package com.calypsan.listenup.client.automotive

import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import androidx.media3.session.MediaConstants
import androidx.media3.session.SessionError
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.isInShell
import com.calypsan.listenup.client.localization.SystemStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map

/**
 * Whether the Auto browse surface should answer with the typed signed-out error instead of
 * content (#1239): a decided sign-in outside the shell ([isInShell]). The transient startup states
 * ([AuthState.Initializing], [AuthState.CheckingServer]) must NOT flash a sign-in prompt — browse
 * reads Room and works offline while a stored session is being restored — and a lapsed session is
 * in the shell: credentials are dead but local data is intact (never stranded), so browse serves the
 * Room mirror, exactly like the in-app shell's non-blocking "sign in to sync" affordance.
 *
 * Read through [isInShell] so the mapping exists once: `AssistantReadiness.signedIn` tells an
 * assistant no one is signed in for exactly these states.
 */
internal fun browseNeedsSignIn(state: AuthState): Boolean =
    !state.isInShell && state !is AuthState.Initializing && state !is AuthState.CheckingServer

/**
 * Emits once for every change in whether [browseNeedsSignIn] walls the browse tree, either way, in
 * [this] auth state stream (#1245).
 *
 * A head unit caches what it was last told and has no reason of its own to ask again. Signed in on
 * the phone, the car kept showing the wall; signed out on the phone, it kept showing the library;
 * and a tree served while the sign-in was still undecided stayed as it was once the sign-in turned
 * out to be signed out. This is the signal that closes all three; the caller answers it with
 * `notifyChildrenChanged` so the browse tree re-queries in place.
 *
 * Derived from [browseNeedsSignIn] rather than matching states directly, so the change can never
 * disagree with the gate that produced the error — notably `SessionLapsed`, which does not gate
 * browse and so is not a change worth refreshing for.
 *
 * The current state is dropped: a service that starts up has nothing to refresh, and only a
 * genuine transition is a change.
 */
internal fun Flow<AuthState>.browseWallChanges(): Flow<Unit> =
    map { browseNeedsSignIn(it) }
        .distinctUntilChanged()
        .drop(1)
        .map { }

/**
 * Typed browse errors for Android Auto — honest-over-silent in the car (#1239).
 */
internal object AutoBrowseErrors {
    /**
     * Authentication-expired [SessionError] with the error-resolution extras: the head unit
     * shows the label and deep-links into the app (launch intent; the signed-out app lands on
     * sign-in) when the user taps it on the phone.
     */
    fun signedOutError(
        context: Context,
        strings: SystemStrings,
    ): SessionError {
        val launch =
            requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName)) {
                "own package has no launch intent"
            }
        val pending =
            PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE)
        val extras =
            Bundle().apply {
                putString(
                    MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_LABEL_COMPAT,
                    strings.carSignInAction,
                )
                putParcelable(MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_INTENT_COMPAT, pending)
            }
        return SessionError(
            SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED,
            strings.carSignInMessage,
            extras,
        )
    }
}
