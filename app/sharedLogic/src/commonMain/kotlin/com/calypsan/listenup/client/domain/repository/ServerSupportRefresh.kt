package com.calypsan.listenup.client.domain.repository

/** Asks the connected server again what it supports. */
interface ServerSupportRefresh {
    /**
     * For when the listener taps an option that is grayed out: if the server was updated, or couldn't answer before,
     * the option comes alive. Returns at once.
     */
    fun askAgain()
}
