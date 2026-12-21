package com.calypsan.listenup.client.playback

import androidx.media3.common.Player
import androidx.media3.common.Timeline
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.lang.reflect.Proxy
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

class ZeroVolumePauseTest :
    FunSpec({
        test("the volume turned down to zero pauses the book after two seconds, not before") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)

                rig.turnVolume(0)
                advanceTimeBy(2.seconds)
                rig.pauses shouldBe 0
                advanceTimeBy(1.milliseconds)
                rig.pauses shouldBe 1
            }
        }

        test("volume events that repeat zero do not restart the wait") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)

                rig.turnVolume(0)
                advanceTimeBy(1.5.seconds)
                rig.turnVolume(0)
                advanceTimeBy(501.milliseconds)
                rig.pauses shouldBe 1
            }
        }

        test("sweeping past zero and back up keeps the book playing") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)

                rig.turnVolume(0)
                advanceTimeBy(1.9.seconds)
                rig.turnVolume(3)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }

        test("a second visit to zero waits the full two seconds again") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)

                rig.turnVolume(0)
                advanceTimeBy(1.9.seconds)
                rig.turnVolume(3)
                rig.turnVolume(0)
                advanceTimeBy(1.9.seconds)
                rig.pauses shouldBe 0
                advanceTimeBy(101.milliseconds)
                rig.pauses shouldBe 1
            }
        }

        test("turning the volume back up after the pause never starts the book") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.turnVolume(0)
                advanceTimeBy(3.seconds)

                rig.turnVolume(8)
                advanceTimeBy(1.minutes)

                rig.playWhenReady shouldBe false
                rig.starts shouldBe 0
            }
        }

        test("play pressed at zero plays, however long the volume stays there") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.turnVolume(0)
                advanceTimeBy(3.seconds)
                rig.pauses shouldBe 1

                rig.press(play = true)
                rig.turnVolume(0)
                rig.moveTo(Player.STATE_BUFFERING)
                rig.moveTo(Player.STATE_READY)
                advanceTimeBy(1.minutes)

                rig.playWhenReady shouldBe true
                rig.pauses shouldBe 1
            }
        }

        test("a book started at zero still pauses when the volume goes up and comes back down") {
            runTest {
                val rig = Rig(this, volume = 0)
                rig.press(play = true)
                rig.turnVolume(5)
                rig.turnVolume(0)
                advanceTimeBy(3.seconds)
                rig.pauses shouldBe 1
            }
        }

        test("a pause and a fresh play inside the two seconds is a choice to play at zero") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.turnVolume(0)
                advanceTimeBy(1.seconds)
                rig.press(play = false)
                rig.press(play = true)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }

        test("another book started inside the two seconds plays") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.turnVolume(0)
                advanceTimeBy(1.seconds)
                rig.pause.onTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }

        test("a finished book played again at zero plays, though play was never let go") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.moveTo(Player.STATE_ENDED)
                rig.turnVolume(0)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0

                rig.moveTo(Player.STATE_BUFFERING)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }

        test("a stall during the two seconds does not save the book from pausing") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.turnVolume(0)
                rig.moveTo(Player.STATE_BUFFERING)
                advanceTimeBy(3.seconds)
                rig.pauses shouldBe 1
            }
        }

        test("a dropped stream that recovers inside the two seconds is not a press of play") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.turnVolume(0)
                advanceTimeBy(1.seconds)
                rig.moveTo(Player.STATE_IDLE)
                rig.moveTo(Player.STATE_BUFFERING)
                rig.moveTo(Player.STATE_READY)
                advanceTimeBy(1.9.seconds)
                rig.pauses shouldBe 0
                advanceTimeBy(101.milliseconds)
                rig.pauses shouldBe 1
            }
        }

        test("a book chosen at zero goes on playing after its stream drops and recovers") {
            runTest {
                val rig = Rig(this, volume = 0)
                rig.press(play = true)
                rig.moveTo(Player.STATE_IDLE)
                rig.moveTo(Player.STATE_BUFFERING)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }

        test("zero during a call leaves the book to come back, and only then counts the two seconds") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.suppress(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
                rig.turnVolume(0)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0

                rig.suppress(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
                advanceTimeBy(1.9.seconds)
                rig.pauses shouldBe 0
                advanceTimeBy(101.milliseconds)
                rig.pauses shouldBe 1
            }
        }

        test("a call that starts inside the two seconds cancels the pause") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.turnVolume(0)
                advanceTimeBy(1.seconds)
                rig.suppress(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }

        test("a book chosen at zero goes on playing after a call") {
            runTest {
                val rig = Rig(this, volume = 0)
                rig.press(play = true)
                rig.suppress(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
                rig.suppress(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }

        test("a paused local player is left alone, which is how it stands while a Cast device plays") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.press(play = false)
                rig.turnVolume(0)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }

        test("handing the book to a Cast device inside the two seconds cancels the pause") {
            runTest {
                val rig = Rig(this)
                rig.press(play = true)
                rig.turnVolume(0)
                advanceTimeBy(1.seconds)
                rig.press(play = false)
                advanceTimeBy(1.minutes)
                rig.pauses shouldBe 0
            }
        }
    })

/** A local player and a volume dial, reporting to the [ZeroVolumePause] under test as ExoPlayer and Android do. */
private class Rig(
    scope: TestScope,
    private var volume: Int = 7,
) {
    var playWhenReady = false
        private set
    var pauses = 0
        private set
    var starts = 0
        private set
    private var state = Player.STATE_READY
    private var suppression = Player.PLAYBACK_SUPPRESSION_REASON_NONE

    private val player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getPlayWhenReady" -> playWhenReady
                "getPlaybackState" -> state
                "getPlaybackSuppressionReason" -> suppression
                "pause" -> press(play = false).also { pauses++ }
                "play" -> starts++
                else -> error("unexpected ${method.name}")
            }
        } as Player

    val pause = ZeroVolumePause(player, isSilent = { volume == 0 }, scope = scope.backgroundScope)

    fun press(play: Boolean) {
        playWhenReady = play
        pause.onPlayWhenReadyChanged(play, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
    }

    fun moveTo(playbackState: Int) {
        state = playbackState
        pause.onPlaybackStateChanged(playbackState)
    }

    fun suppress(reason: Int) {
        suppression = reason
        pause.onPlaybackSuppressionReasonChanged(reason)
    }

    fun turnVolume(to: Int) {
        volume = to
        pause.onVolumeChanged()
    }
}
