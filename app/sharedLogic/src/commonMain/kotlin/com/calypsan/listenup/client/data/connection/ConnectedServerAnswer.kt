package com.calypsan.listenup.client.data.connection

import kotlinx.coroutines.flow.Flow

/**
 * What the server said it can do since the app last connected to it.
 *
 * [ServerAbilitiesStore] keeps the last answer across connections, which is right for what a screen shows. Whatever
 * refuses a call, or decides what becomes of a waiting edit, needs this one: the server may have been updated, or put
 * back, while the app was away from it.
 */
internal interface ConnectedServerAnswer {
    /** Its abilities, or null while it hasn't answered on this connection or there is no connection. */
    fun abilities(): ServerAbilities?

    /** Emits each time the server has answered, so what waited for that can go. */
    val answers: Flow<Unit>
}
