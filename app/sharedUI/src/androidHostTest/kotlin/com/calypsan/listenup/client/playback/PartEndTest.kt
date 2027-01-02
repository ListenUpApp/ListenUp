package com.calypsan.listenup.client.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.playback.TimelineFileInput
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.lang.reflect.Proxy

private val book = BookId("winter-tales")

/** A part of a two-hour book. */
internal fun part(
    startMs: Long,
    endMs: Long,
) = PlayingPart(
    entryId = ReadingOrderEntryId("part"),
    bookId = book,
    name = "The Snow Queen",
    startMs = startMs,
    endMs = endMs,
    bookDurationMs = 7_200_000L,
)

/** The end of a part on the Android player, over a book of two files that change at 100 s. The part ends in the second. */
class PartEndTest :
    FunSpec({
        val part = part(startMs = 50_000, endMs = 150_000)

        test("the player wakes it at the end, in the file and at the place it lies in, and it stops there once") {
            val rig = PartEndRig(part, positionMs = 60_000)
            rig.plays()
            rig.wakesAt shouldBe (1 to 49_999L)

            rig.positionMs = 150_040
            rig.onReached()
            rig.playWhenReady shouldBe false
            rig.positionMs shouldBe part.stopMs
            rig.published shouldBe part.stopMs
            rig.pausedAt shouldBe [150_040L]
        }

        test("on a receiver that wakes nobody, the next poll stops it") {
            val rig = PartEndRig(part, positionMs = 149_900)
            rig.plays()
            rig.partEnd.check()
            rig.playWhenReady shouldBe true
            rig.positionMs = 150_700
            rig.partEnd.check()
            rig.playWhenReady shouldBe false
            rig.positionMs shouldBe part.stopMs
        }

        test("a seek past the end ends it there, and one before the start stays at the start") {
            val rig = PartEndRig(part, positionMs = 60_000)
            rig.plays()
            rig.seeks(40_000)
            rig.positionMs shouldBe 50_000
            rig.published shouldBe 50_000
            rig.playWhenReady shouldBe true

            rig.seeks(700_000)
            rig.positionMs shouldBe part.stopMs
            rig.published shouldBe part.stopMs
            rig.playWhenReady shouldBe false
        }

        test("moved to its end and away from it while paused, it says so, and once for each") {
            val rig = PartEndRig(part, positionMs = 60_000)
            rig.seeks(70_000)
            rig.movedAtRest shouldBe []

            rig.seeks(700_000)
            rig.seeks(part.stopMs)
            rig.movedAtRest shouldBe [part.stopMs]

            rig.seeks(80_000)
            rig.movedAtRest shouldBe [part.stopMs, 80_000L]
        }

        test("stopped at its end as it played, it leaves the saying to the pause") {
            val rig = PartEndRig(part, positionMs = 60_000)
            rig.plays()
            rig.positionMs = 150_040
            rig.onReached()
            rig.movedAtRest shouldBe []

            rig.seeks(60_000)
            rig.plays()
            rig.seeks(700_000)
            rig.movedAtRest shouldBe [60_000L]
        }

        test("a player that something else moved to before the start is brought back, and plays on") {
            val rig = PartEndRig(part, positionMs = 60_000)
            rig.plays()
            rig.positionMs = 20_000
            rig.partEnd.check()
            rig.positionMs shouldBe part.startMs
            rig.published shouldBe part.startMs
            rig.playWhenReady shouldBe true
        }

        test("audio that is over leaves it resting at its end, once") {
            val rig = PartEndRig(part, positionMs = 149_000)
            rig.plays()
            rig.partEnd.onPlaybackStateChanged(Player.STATE_ENDED)
            rig.partEnd.onPlaybackStateChanged(Player.STATE_ENDED)
            rig.pausedAt.size shouldBe 1
            rig.positionMs shouldBe part.stopMs
        }

        test("audio that breaks in its last moment leaves it at its end, and the app is told so") {
            val rig = PartEndRig(part, positionMs = 149_500)
            rig.plays()
            rig.partEnd.end() shouldBe part
            rig.playWhenReady shouldBe false
            rig.positionMs shouldBe part.stopMs
            rig.published shouldBe part.stopMs
        }

        test("at three times the speed, it stops at the first poll past the end") {
            val rig = PartEndRig(part, positionMs = 148_500)
            rig.plays()
            repeat(3) {
                rig.positionMs += 750
                rig.partEnd.check()
            }
            rig.pausedAt shouldBe [150_000L]
            rig.positionMs shouldBe part.stopMs
        }

        test("the book itself is never stopped, nor once the listener has left the part") {
            val rig = PartEndRig(part, positionMs = 60_000)
            rig.plays()
            rig.playing = null
            rig.positionMs = 150_500
            rig.onReached()
            rig.seeks(10_000)
            rig.partEnd.check()
            rig.playWhenReady shouldBe true
            rig.positionMs shouldBe 10_000
        }
    })

private class PartEndRig(
    var playing: PlayingPart?,
    var positionMs: Long,
) : PlaybackTransport {
    var playWhenReady = false
    var published: Long? = null
    var wakesAt: Pair<Int, Long>? = null
    var onReached: () -> Unit = {}
    val pausedAt = mutableListOf<Long>()
    val movedAtRest = mutableListOf<Long>()

    private val timeline =
        PlaybackTimeline.build(
            bookId = book,
            files =
                [
                    TimelineFileInput("af-1", "1.mp3", "mp3", 100_000L, 1L, null, "https://s/1"),
                    TimelineFileInput("af-2", "2.mp3", "mp3", 7_100_000L, 1L, null, "https://s/2"),
                ],
        )

    val partEnd =
        PartEnd(
            transport = this,
            timeline = { timeline },
            wakeAt = { index, ms, reached ->
                wakesAt = index to ms
                onReached = reached
                { wakesAt = null }
            },
            publish = { published = it },
            movedAtRest = { _, ms -> movedAtRest += ms },
        )

    private val player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
            when (method.name) {
                "pause" -> {
                    pausedAt += positionMs
                    playWhenReady = false
                }

                "seekTo" -> {
                    moved(timeline.toBookPosition(args[0] as Int, args[1] as Long))
                }

                "getPlayWhenReady" -> {
                    playWhenReady
                }

                else -> {
                    error("not asked of a player here: ${method.name}")
                }
            }
        } as Player

    fun plays() {
        playWhenReady = true
        partEnd.onIsPlayingChanged(true)
    }

    fun seeks(toMs: Long) = moved(toMs)

    private fun moved(toMs: Long) {
        val from = positionInfo(positionMs)
        positionMs = toMs
        partEnd.onPositionDiscontinuity(from, positionInfo(toMs), Player.DISCONTINUITY_REASON_SEEK)
    }

    private fun positionInfo(ms: Long) =
        timeline.resolve(ms).run {
            Player.PositionInfo(null, mediaItemIndex, null, null, 0, positionInFileMs, positionInFileMs, C.INDEX_UNSET, C.INDEX_UNSET)
        }

    override fun activeTransportPlayer(): Player = player

    override fun bookRelativePositionMs(): Long = positionMs

    override fun playingPart(): PlayingPart? = playing

    override fun applyResumeSpeed(speed: Float) = Unit
}
