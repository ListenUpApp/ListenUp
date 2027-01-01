package com.calypsan.listenup.client.domain.repository

/** What the server doesn't have yet, for whoever is about to delete it: signing out and removing a profile both do. */
fun interface UnsentEdits {
    /**
     * Sends what is waiting, for a few seconds at most. False when something would be lost: it is waiting still, the app
     * has given it up, or there is no telling.
     */
    suspend fun send(): Boolean
}
