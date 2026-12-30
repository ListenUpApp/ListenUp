package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.core.SecureStorage

/**
 * Keeps the local library copy to one person.
 *
 * The copy in Room — positions, shelves, history, sync cursors — belongs to whoever was signed in
 * when it was pulled. A lapsed session deliberately keeps it so that person can go on listening
 * offline and sign back in. This guard runs before any OTHER sign-in is persisted and wipes the copy
 * first when the incoming user is not its owner. The user-side twin of [AdoptServerUseCase], which
 * makes the same decision about the server.
 *
 * Whoever signs in, [dropConnections] ends what is still connected as the session before: a password reset, for one,
 * ends that session on the server, which then refuses every call on them.
 *
 * A server that was installed again knows everybody by a new user id, so its owner looks like someone else. That is
 * told by the server and not the person: [newServerHere] names the server that answers here now when it isn't the one
 * the library came from. The library is of no use to anyone then, so not even a PIN keeps it, and [serverReplaced]
 * records whose the next one is.
 */
internal class LibraryOwnerGuard(
    private val secureStorage: SecureStorage,
    private val persistedUserId: suspend () -> String?,
    private val storedUserId: suspend () -> String?,
    private val localSignOut: suspend () -> Unit,
    private val deleteDeviceFiles: suspend () -> Unit,
    private val hasPin: suspend () -> Boolean,
    private val dropConnections: suspend () -> Unit,
    private val newServerHere: suspend () -> String?,
    private val serverReplaced: suspend (instanceId: String) -> Unit,
) {
    /** Call before the incoming session's user or tokens are written anywhere. */
    suspend fun beforeSignIn(incomingUserId: String) {
        // The recorded owner decides. An install from before it was recorded has only the lapsed
        // session's user id, or failing that the user row still in the database, to say whose copy this is.
        // An owner that can't be read right now is not "none recorded": the sign-in fails before anything changes.
        val owner = secureStorage.readCredential(KEY_LIBRARY_OWNER_USER_ID) ?: persistedUserId() ?: storedUserId()
        if (owner != null && owner != incomingUserId) {
            val newServer = newServerHere()
            // A PIN says this device may be shared: whoever holds it now must not be able to erase the owner's copy.
            if (newServer == null && hasPin()) throw NotYourProfileException()
            localSignOut()
            deleteDeviceFiles()
            newServer?.let { serverReplaced(it) }
        }
        // Recorded only after the wipe succeeded: a failed wipe must be retried, not skipped next time.
        secureStorage.save(KEY_LIBRARY_OWNER_USER_ID, incomingUserId)
        dropConnections()
    }

    private companion object {
        const val KEY_LIBRARY_OWNER_USER_ID = "library_owner_user_id"
    }
}

/** A sign-in into a profile that a PIN keeps for someone else. */
internal class NotYourProfileException : Exception("the profile has a PIN and another owner")
