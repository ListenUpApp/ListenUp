package com.calypsan.listenup.web.playback

import com.calypsan.listenup.client.playback.PlaybackState
import com.calypsan.listenup.web.dom.WebAudioContext
import com.calypsan.listenup.web.dom.WebAudioNode
import com.calypsan.listenup.web.dom.WebGainNode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.w3c.dom.HTMLAudioElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.EventTarget
import kotlin.js.Promise

private const val BOOST_DB = 6f

private const val BOOK_MS = 5_000L

/**
 * An audio context that runs until the browser takes the audio away. A resume then stays pending, as a real one does
 * without a gesture, so nothing that waits for it can pass here.
 */
private class FakeAudioContext : WebAudioContext {
    private val events = js("new EventTarget()").unsafeCast<EventTarget>()

    override var state: String = "running"
        private set

    /** Resumes asked for since the browser last took the audio away. */
    var resumes = 0
        private set

    override val destination: dynamic = null

    override fun createMediaElementSource(element: HTMLAudioElement): WebAudioNode =
        js("({ connect: function() {} })").unsafeCast<WebAudioNode>()

    override fun createGain(): WebGainNode = js("({ gain: { value: 1 }, connect: function() {} })").unsafeCast<WebGainNode>()

    override fun resume(): Promise<Unit> {
        resumes++
        return if (state == "running") Promise.resolve(Unit) else Promise { _, _ -> }
    }

    override fun close(): Promise<Unit> = Promise.resolve(Unit)

    override fun addEventListener(
        type: String,
        listener: (Event) -> Unit,
    ) = events.addEventListener(type, listener)

    override fun removeEventListener(
        type: String,
        listener: (Event) -> Unit,
    ) = events.removeEventListener(type, listener)

    /** The browser stops the context: `suspended`, or Safari's `interrupted` for a phone call. */
    fun stop(state: String = "suspended") {
        this.state = state
        resumes = 0
        events.dispatchEvent(Event("statechange"))
    }
}

/**
 * A boosted book is heard only through its audio context, for good. When the browser suspends that context the book
 * goes silent under a moving playhead, unless something asks for it back.
 */
class BoostSurvivesSuspensionTest :
    FunSpec({
        /** A playing book whose sound goes through [context]. */
        suspend fun boosted(context: FakeAudioContext): HtmlAudioPlayer {
            val player = HtmlAudioPlayer(openAudioContext = { context })
            player.load([silentSegment(BOOK_MS)])
            player.setGainDb(BOOST_DB)
            player.boostAttached shouldBe true
            player.play()
            player.awaitState(PlaybackState.Playing)
            return player
        }

        ["suspended", "interrupted"].forEach { state ->
            test("a context $state while the book plays is asked to resume") {
                val context = FakeAudioContext()
                val player = boosted(context)

                context.stop(state)

                context.resumes shouldBe 1
                player.releasePlayer()
            }
        }

        test("a context suspended while the book is paused waits for Play, and Play does not wait for it") {
            val context = FakeAudioContext()
            val player = boosted(context)
            player.pause()
            player.awaitState(PlaybackState.Paused)

            context.stop()
            context.resumes shouldBe 0

            player.play()
            context.resumes shouldBe 1
            player.awaitState(PlaybackState.Playing)
            player.releasePlayer()
        }

        test("a released player leaves its context alone") {
            val context = FakeAudioContext()
            boosted(context).releasePlayer()

            context.stop()

            context.resumes shouldBe 0
        }

        test("a player revived after a release looks after its context again") {
            val context = FakeAudioContext()
            val player = boosted(context)
            player.releasePlayer()
            player.load([silentSegment(BOOK_MS)])
            player.play()
            player.awaitState(PlaybackState.Playing)

            context.stop()

            context.resumes shouldBe 1
            player.releasePlayer()
        }
    })
