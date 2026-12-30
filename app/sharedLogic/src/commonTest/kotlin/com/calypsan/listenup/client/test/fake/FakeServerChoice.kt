package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.client.domain.repository.ServerChoice

/** Records whether somebody is choosing a server, and whether they turned back. */
class FakeServerChoice : ServerChoice {
    override var canTurnBack = false
        private set
    override var hasTurnedBack = false
        private set

    override fun begin() {
        canTurnBack = true
    }

    override fun turnBack() {
        canTurnBack = false
        hasTurnedBack = true
    }
}
