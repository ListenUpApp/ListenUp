package com.calypsan.listenup.client.playback

import androidx.media3.common.Player
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.lang.reflect.Proxy

class IdleReleaseTest :
    FunSpec({
        test("an idle release saves the position, then stops and empties the player, then announces it") {
            val events = mutableListOf<String>()

            releaseIdlePlayer(
                player = playerRecording(events),
                savePosition = { events += "save" },
                announceRelease = { events += "announce" },
            )

            events shouldBe ["save", "stop", "clearMediaItems", "announce"]
        }

        test("a player that lets go of its book keeps nothing a headset's Play could start unsaved") {
            val events = mutableListOf<String>()

            playerRecording(events).letGoOfBook()

            events shouldBe ["stop", "clearMediaItems"]
        }
    })

/** A player that only writes down what it is told, in [events]. */
private fun playerRecording(events: MutableList<String>): Player =
    Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
        events += method.name
        null
    } as Player
