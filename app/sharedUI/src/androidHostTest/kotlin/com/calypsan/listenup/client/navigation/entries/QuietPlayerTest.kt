package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.features.nowplaying.chapteredState
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PrimaryControl
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.minutes

/** The book in the player while somebody speaks to the search. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuietPlayerTest :
    FunSpec({
        test("a book that plays pauses, and plays on after") {
            withPlayer {
                quiet.begin()
                becomes(PlayerPhase.Paused)
                quiet.end()
                runCurrent()
                calls shouldContainExactly ["pause", "play or pause"]
            }
        }

        test("a paused book stays paused") {
            withPlayer(PlayerPhase.Paused) {
                quiet.begin()
                quiet.end()
                runCurrent()
                calls.shouldBeEmpty()
            }
        }

        context("speech that ends before the pause has arrived") {
            test("plays the book on once it has, and not before") {
                withPlayer {
                    quiet.begin()
                    quiet.end()
                    runCurrent()
                    calls shouldContainExactly ["pause"]

                    becomes(PlayerPhase.Paused)
                    calls shouldContainExactly ["pause", "play or pause"]
                }
            }

            test("also when the book stalls in between") {
                withPlayer {
                    quiet.begin()
                    quiet.end()
                    becomes(PlayerPhase.Buffering)
                    becomes(PlayerPhase.Paused)
                    calls shouldContainExactly ["pause", "play or pause"]
                }
            }

            test("and begins again keeps the book quiet until that ends too") {
                withPlayer {
                    quiet.begin()
                    quiet.end()
                    quiet.begin()
                    becomes(PlayerPhase.Paused)
                    calls shouldContainExactly ["pause"]

                    quiet.end()
                    runCurrent()
                    calls shouldContainExactly ["pause", "play or pause"]
                }
            }

            test("leaves the book alone when it finishes, or another one is loaded") {
                withPlayer {
                    quiet.begin()
                    quiet.end()
                    becomes(PlayerPhase.Finished)
                    becomes(PlayerPhase.Paused)
                    calls shouldContainExactly ["pause"]
                }
                withPlayer {
                    quiet.begin()
                    quiet.end()
                    becomes(PlayerPhase.Paused, id = "another")
                    calls shouldContainExactly ["pause"]
                }
            }

            test("doesn't undo somebody's own pause much later, should its own never arrive") {
                withPlayer {
                    quiet.begin()
                    quiet.end()
                    advanceTimeBy(1.minutes)
                    becomes(PlayerPhase.Paused)
                    calls shouldContainExactly ["pause"]
                }
            }
        }

        context("a book that somebody else saw to while it was quiet is left alone") {
            listOf(
                PlayerPhase.Playing,
                PlayerPhase.Preparing,
                PlayerPhase.Buffering,
                PlayerPhase.Finished,
                PlayerPhase.Reconnecting,
            ).forEach { phase ->
                test("$phase") {
                    withPlayer {
                        quiet.begin()
                        becomes(PlayerPhase.Paused)
                        becomes(phase)
                        quiet.end()
                        runCurrent()
                        calls shouldContainExactly ["pause"]
                    }
                }
            }

            test("resumed, and paused again") {
                withPlayer {
                    quiet.begin()
                    becomes(PlayerPhase.Paused)
                    becomes(PlayerPhase.Playing)
                    becomes(PlayerPhase.Paused)
                    quiet.end()
                    runCurrent()
                    calls shouldContainExactly ["pause"]
                }
            }
        }

        test("it pauses again the next time somebody speaks") {
            withPlayer {
                repeat(2) {
                    quiet.begin()
                    becomes(PlayerPhase.Paused)
                    quiet.end()
                    becomes(PlayerPhase.Playing)
                }
                calls shouldContainExactly ["pause", "play or pause", "pause", "play or pause"]
            }
        }
    })

/** A player that does nothing by itself: the test says when what was asked of it has happened. */
@OptIn(ExperimentalCoroutinesApi::class)
private class PlayerRig(
    private val scope: TestScope,
    phase: PlayerPhase,
) {
    val calls = mutableListOf<String>()
    private val state = MutableStateFlow<PlayerUiState>(loaded(phase))
    val quiet =
        QuietPlayer(
            states = state,
            scope = scope.backgroundScope,
            pause = { calls += "pause" },
            playPause = { calls += "play or pause" },
        )

    fun becomes(
        phase: PlayerPhase,
        id: String? = null,
    ) {
        scope.runCurrent()
        state.value = loaded(phase, id)
        scope.runCurrent()
    }

    fun runCurrent() = scope.runCurrent()

    fun advanceTimeBy(time: kotlin.time.Duration) = scope.advanceTimeBy(time)

    private fun loaded(
        phase: PlayerPhase,
        id: String? = null,
    ): PlayerUiState.Loaded {
        val state = chapteredState(phase = phase, primary = PrimaryControl.Play)
        return if (id == null) state else state.copy(book = state.book.copy(id = id))
    }
}

private fun withPlayer(
    phase: PlayerPhase = PlayerPhase.Playing,
    block: PlayerRig.() -> Unit,
) = runTest { PlayerRig(this, phase).block() }
