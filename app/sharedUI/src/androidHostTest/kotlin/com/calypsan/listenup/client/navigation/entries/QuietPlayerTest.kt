package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.features.nowplaying.chapteredState
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly

/** The book in the player while somebody speaks to the search. */
class QuietPlayerTest :
    FunSpec({
        /** What was asked of a player that is in phase [begin] when they start to speak, and in [end] once they are done. */
        fun asked(
            begin: PlayerPhase,
            end: PlayerPhase,
        ): List<String> {
            fun loaded(phase: PlayerPhase) = chapteredState(phase = phase, primary = PrimaryControl.Play)
            var state: PlayerUiState = loaded(begin)
            val calls = mutableListOf<String>()
            val quiet = QuietPlayer({ state }, pause = { calls += "pause" }, playPause = { calls += "play or pause" })
            quiet.begin()
            state = loaded(end)
            quiet.end()
            return calls
        }

        test("a book that plays pauses, and plays on after") {
            asked(PlayerPhase.Playing, PlayerPhase.Paused) shouldContainExactly ["pause", "play or pause"]
        }

        test("a paused book stays paused") {
            asked(PlayerPhase.Paused, PlayerPhase.Paused).shouldBeEmpty()
        }

        context("a book that is no longer merely paused is left alone") {
            listOf(
                PlayerPhase.Playing,
                PlayerPhase.Preparing,
                PlayerPhase.Buffering,
                PlayerPhase.Finished,
                PlayerPhase.Reconnecting,
            ).forEach { phase ->
                test("$phase") { asked(PlayerPhase.Playing, phase) shouldContainExactly ["pause"] }
            }
        }
    })
