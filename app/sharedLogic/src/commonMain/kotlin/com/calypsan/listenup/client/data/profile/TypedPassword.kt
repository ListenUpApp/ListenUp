package com.calypsan.listenup.client.data.profile

import kotlin.concurrent.Volatile

/**
 * The password someone being added has just signed in with, so that it can prove their first PIN too.
 *
 * In memory only, and only while [isWanted]: in any other sign-in the password is let go of at once.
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
}
