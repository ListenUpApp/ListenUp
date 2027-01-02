package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.test.fake.preparedPlaybackFor
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val book = BookId("tales")
private const val BOOK_MS = 300_000L
private val first = playingPart(book, startMs = 0, endMs = 200_000, bookDurationMs = BOOK_MS, entryId = "first")
private val second = playingPart(book, startMs = 100_000, endMs = BOOK_MS, bookDurationMs = BOOK_MS, entryId = "second")

/**
 * Parts of a book on the iPhone's engine. Kotlin sends Swift a load and shows it at once, and Swift takes it a moment
 * later. Until then the player still has the old audio.
 */
class PlayerSessionNativePartTest :
    FunSpec({
        test("the player has the old part until Swift has taken the new one, and the listener's choice stands meanwhile") {
            nativePartSpec {
                play(first)
                swiftTakes(1)
                engine.onPhase(1, EnginePhase.PLAYING)
                engine.onPosition(1, 50_000)
                test.runCurrent()

                // The new part starts inside the old one, so the place Kotlin shows says nothing of which one sounds.
                play(second)
                engine.positionMs.value shouldBe second.startMs
                parts.heldAs(book)?.entryId shouldBe first.entryId
                rig.session.playingPart.value
                    ?.entryId shouldBe second.entryId

                swiftTakes(2)
                parts.heldAs(book)?.entryId shouldBe second.entryId
                engine.onPhase(2, EnginePhase.PLAYING)
                engine.onPosition(2, 101_000)
                test.runCurrent()
                rig.session.playingPart.value
                    ?.entryId shouldBe second.entryId
                rig.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        test("signing out while a part plays leaves neither it nor its book loaded for the next person") {
            nativePartSpec {
                play(first)
                swiftTakes(1)
                engine.onPhase(1, EnginePhase.PLAYING)
                engine.onPosition(1, 50_000)
                test.runCurrent()

                rig.session.signOut()
                test.runCurrent()

                rig.session.state.value shouldBe PlayerSessionState.NothingLoaded
                rig.session.playingPart.value shouldBe null
            }
        }

        test("the book itself, asked for while a part of it plays, isn't taken for that part before Swift has it") {
            nativePartSpec {
                play(first)
                swiftTakes(1)
                engine.onPhase(1, EnginePhase.PLAYING)
                engine.onPosition(1, 50_000)
                test.runCurrent()

                rig.session.playBook(book, 150_000)
                test.runCurrent()
                parts.heldAs(book)?.entryId shouldBe first.entryId
                rig.session.playingPart.value shouldBe null

                swiftTakes(2)
                parts.heldAs(book) shouldBe null
            }
        }

        test("a load Swift takes after the next one was sent is what the player has until it takes that") {
            nativePartSpec {
                play(first)
                play(second)
                swiftTakes(1)
                parts.heldAs(book)?.entryId shouldBe first.entryId
                rig.session.playingPart.value
                    ?.entryId shouldBe second.entryId

                swiftTakes(2)
                parts.heldAs(book)?.entryId shouldBe second.entryId
            }
        }
    })

/** The session over the iPhone's engine, which prepares [book] as the part that is chosen. */
private class NativePartRig(
    val test: TestScope,
) {
    val parts = PlayingParts()

    /** What each load was sent to Swift with, in order. */
    private val sent = mutableListOf<Long>()
    lateinit var engine: NativePlayerEngine
    val rig =
        PlayerSessionRig(test, playingParts = { parts }, playerEngine = { scope ->
            NativePlayerEngine(
                prepare = { id, start ->
                    val part = parts.of(id)
                    val audioId = parts.prepared(id, part)
                    sent += audioId
                    val startMs = (start as? PlaybackStart.At)?.positionMs ?: part?.startMs ?: 0L
                    AppResult.Success(
                        preparedPlaybackFor(id.value, durationMs = BOOK_MS, resumePositionMs = startMs)
                            .copy(audioId = audioId),
                    )
                },
                scope = scope,
                parts = parts,
            ).also { engine = it }
        })

    fun play(part: PlayingPart) {
        rig.session.partPlay.play(part)
        test.runCurrent()
    }

    /** Swift takes the load it was sent as the [number]th. */
    fun swiftTakes(number: Int) {
        engine.onAudioTaken(sent.getOrNull(number - 1).shouldNotBeNull())
        test.runCurrent()
    }
}

private fun nativePartSpec(block: suspend NativePartRig.() -> Unit) =
    runTest {
        val native = NativePartRig(this)
        try {
            native.rig.withBook(book.value, durationMs = BOOK_MS)
            runCurrent()
            native.block()
        } finally {
            native.rig.close()
        }
    }
