package com.calypsan.listenup.client.data.discovery

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * The device's one [browser], for everybody who looks for servers: the list somebody chooses from, and the search for a
 * server that has moved. It stops when the last of them stops, since stopping also empties what it has found.
 */
internal class SharedDiscovery(
    private val browser: ServerDiscoveryService,
) : SynchronizedObject() {
    private val searching = mutableSetOf<Any>()

    /** [browser] for one more user, who starts and stops it as if it were theirs alone. */
    fun user(): ServerDiscoveryService = User()

    private inner class User : ServerDiscoveryService by browser {
        override fun startDiscovery() =
            synchronized(this@SharedDiscovery) {
                searching += this
                // Even when it runs for another: a browse the system refused is tried again.
                browser.startDiscovery()
            }

        override fun stopDiscovery() =
            synchronized(this@SharedDiscovery) {
                searching -= this
                if (searching.isEmpty()) browser.stopDiscovery()
            }
    }
}
