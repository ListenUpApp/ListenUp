package com.calypsan.listenup.client.data.profile

import kotlin.concurrent.Volatile

/**
 * The password someone has just signed in with, or chosen in place of a forgotten one, so that it can prove a new PIN
 * too.
 *
 * In memory only, and only while [isWanted]: in any other case the password is let go of at once.
 */
internal class TypedPassword {
    @Volatile
    var isWanted = false

    @Volatile
    var value: String? = null
        private set

    /** The server accepted [password]. */
    fun accepted(password: String) {
        if (isWanted) value = password
    }

    /** Lets go of it, and of the next one too. */
    fun forget() {
        isWanted = false
        value = null
    }
}
