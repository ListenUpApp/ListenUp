package com.calypsan.listenup.client.test

import com.calypsan.listenup.client.domain.repository.ServerChoice

/** Records whether somebody is choosing a server, and whether they turned back. */
internal class FakeServerChoice(
    private val onBegin: () -> Unit = {},
) : ServerChoice {
    override var canTurnBack = false
        private set
    override var hasTurnedBack = false
        private set

    override fun begin() {
        canTurnBack = true
        onBegin()
    }

    override fun turnBack() {
        canTurnBack = false
        hasTurnedBack = true
    }
}
