package com.calypsan.listenup.client.data.profile

import kotlinx.coroutines.flow.Flow
import com.calypsan.listenup.api.result.AppResult

/** What a platform does around a change of profile, so nothing on it still holds the previous person's objects. */
internal interface ProfileUi {
    /** Puts away every screen and the player, and returns once they are gone. */
    suspend fun leave()

    /** Shows the app again as [stage] says, reading everything afresh. */
    suspend fun enter(stage: DeviceStage)
}

/** Opens and closes the whole object graph of a profile. At most one is open. */
internal interface ProfileGraphs {
    /** Opens [home], its database included, so a broken one fails here and not on a screen. */
    suspend fun open(home: ProfileHome): ProfileAccount

    /** The account of the graph that is open. */
    fun account(): ProfileAccount

    /** Closes the open graph, however far it got. */
    suspend fun close()
}

/** What [SharedDevice] asks of the person whose graph is open. */
internal interface ProfileAccount {
    /** Whoever is signed in here, or null when nobody is. */
    suspend fun person(): ProfilePerson?

    /** [person], now and whenever that changes. */
    fun observePerson(): Flow<ProfilePerson?>

    /** Their photo, now and whenever it, its framing or its file changes. Brings the file here when it is missing. */
    fun observePhoto(): Flow<LibraryPhoto>

    /** The server this profile is on, or null when it has none. */
    suspend fun server(): KnownServer?

    /** Puts an empty profile on [server], so whoever signs in next needn't find it. */
    suspend fun startOn(server: KnownServer)

    /**
     * Clears a library that came from another server than this device uses by now, because somebody else was here when
     * that one was replaced. Whoever's it is signs in again.
     */
    suspend fun catchUpWithServer()

    /** From now on holds on to the password someone signs in with or resets theirs to, for [typedPassword]. */
    fun holdTypedPassword()

    /** The password the server took from them since [holdTypedPassword], or null when nobody has. */
    fun typedPassword(): String?

    /** Signs the same person in again, which proves it is them and brings a lapsed session back. */
    suspend fun signIn(
        email: String,
        password: String,
    ): AppResult<Unit>

    /** Brings this device's copy of the PIN up to date with the account. */
    suspend fun refreshPin(): AppResult<Unit>

    /** [refreshPin] while their library is closed. What is known of their server is normally read by a library opening. */
    suspend fun refreshPinBehindTheList(): AppResult<Unit>

    suspend fun setPin(
        pin: String,
        password: String,
    ): AppResult<Unit>

    /** Sends every edit still waiting on this device. False when some are left. */
    suspend fun sendUnsent(): Boolean

    /** Ends the session, on the server too if it can be reached, and clears the library. */
    suspend fun signOut()
}
