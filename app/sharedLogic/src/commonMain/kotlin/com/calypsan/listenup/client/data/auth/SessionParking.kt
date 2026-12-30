package com.calypsan.listenup.client.data.auth

import kotlinx.coroutines.flow.StateFlow

/**
 * Keeps a session out of reach while another server answers at this device's address.
 *
 * To everything else a parked session has lapsed: nothing is sent, and the library stays as it is. Only signing in to
 * the other server ends it for good. When its own server is back, it goes on as if nothing had happened.
 */
internal interface SessionParking {
    val isParked: StateFlow<Boolean>

    /** Parks the session there is. Without one, nothing happens. */
    suspend fun park()

    /** Goes on with the parked session, unless somebody has signed in since. */
    suspend fun unpark()
}
