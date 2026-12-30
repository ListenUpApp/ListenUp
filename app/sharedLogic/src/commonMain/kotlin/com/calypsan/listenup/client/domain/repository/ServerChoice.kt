package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.client.domain.model.AuthState

/**
 * Looking for another server than the one this device uses.
 *
 * Looking changes nothing that is stored: the old server stays this device's until another has answered and been
 * chosen, so whoever turns back, or closes the app, is where they were.
 */
interface ServerChoice {
    /** Whether [turnBack] leads anywhere. False on a device that has no server yet. */
    val canTurnBack: Boolean

    /**
     * Whether somebody has already looked and turned back. Android's Back leads from signing in to the servers, so
     * without this it would go round between the two and never leave the app.
     */
    val hasTurnedBack: Boolean

    /** Shows the servers there are, as [AuthState.NeedsServerUrl]. */
    fun begin()

    /** Back to where [begin] was called, on the old server. Does nothing once another has been chosen. */
    fun turnBack()
}
