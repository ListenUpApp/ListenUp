package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.seconds

private const val HOUR = 3_600_000L
private const val START = 1_800_000L
private const val SKIP = 30_000L

/** After a long skip the place the listener left stays on offer for a while. */
class PlaceLeftTest :
    FunSpec({
        fun withPlaying(body: TestScope.(PlayerSessionRig) -> Unit) =
            runTest {
                val rig = PlayerSessionRig(this)
                try {
                    rig.withBook("b1", durationMs = 2 * HOUR)
                    rig.withBook("b2", durationMs = 2 * HOUR)
                    runCurrent()
                    rig.session.playBook(BookId("b1"), START)
                    runCurrent()
                    body(rig)
                } finally {
                    rig.close()
                }
            }

        fun PlayerSessionRig.place() = session.placeLeft.value

        test("one short skip offers no way back") {
            withPlaying { rig ->
                rig.session.skipForward()
                runCurrent()
                rig.place() shouldBe null
            }
        }

        test("skips in one go add up, and the way back leads to where the first began") {
            withPlaying { rig ->
                rig.session.seekTo(START + SKIP)
                runCurrent()
                rig.session.seekTo(START + 2 * SKIP)
                runCurrent()
                rig.place() shouldBe PlaceLeft(BookId("b1"), START)
            }
        }

        test("a jump back counts as well as one forward") {
            withPlaying { rig ->
                rig.session.seekTo(0)
                runCurrent()
                rig.place() shouldBe PlaceLeft(BookId("b1"), START)
            }
        }

        test("the offer lasts thirty seconds from the last long skip") {
            withPlaying { rig ->
                rig.session.seekTo(HOUR)
                advanceTimeBy(20.seconds)
                rig.session.seekTo(HOUR + SKIP)
                advanceTimeBy(29.seconds)
                rig.place() shouldBe PlaceLeft(BookId("b1"), START)
                advanceTimeBy(2.seconds)
                rig.place() shouldBe null
            }
        }

        test("short skips a while apart are separate, however many there are") {
            withPlaying { rig ->
                repeat(5) { times ->
                    rig.session.seekTo(START + (times + 1) * SKIP)
                    advanceTimeBy(20.seconds)
                }
                rig.place() shouldBe null
            }
        }

        test("coming back near the place takes the offer away") {
            withPlaying { rig ->
                rig.session.seekTo(HOUR)
                runCurrent()
                rig.session.seekTo(START + SKIP)
                runCurrent()
                rig.place() shouldBe null
            }
        }

        test("going back returns to the place and ends the offer") {
            withPlaying { rig ->
                rig.session.seekTo(HOUR)
                runCurrent()
                rig.session.placeLeft.value
                    ?.let { rig.session.seekTo(it.positionMs) }
                runCurrent()
                rig.session.positionMs.value shouldBe START
                rig.place() shouldBe null
            }
        }

        test("another book ends the offer") {
            withPlaying { rig ->
                rig.session.seekTo(HOUR)
                runCurrent()
                rig.session.playBook(BookId("b2"), 0)
                runCurrent()
                rig.place() shouldBe null
                rig.session.placeLeft.value
                    ?.let { rig.session.seekTo(it.positionMs) }
                runCurrent()
                rig.session.positionMs.value shouldBe 0
            }
        }
    })
