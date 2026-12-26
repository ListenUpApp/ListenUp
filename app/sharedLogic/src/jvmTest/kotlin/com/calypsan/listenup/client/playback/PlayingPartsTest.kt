package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

private val TALES = BookId("tales")
private val NOVEL = BookId("novel")
private val snowQueen = playingPart(TALES, startMs = 0, endMs = 100, bookDurationMs = 200, entryId = "snow-queen")
private val matchGirl = playingPart(TALES, startMs = 100, endMs = 200, bookDurationMs = 200, entryId = "match-girl")

/** What the audio in the player is, kept apart from what the listener chose. */
class PlayingPartsTest :
    FunSpec({
        lateinit var parts: PlayingParts
        var silenced = 0
        beforeTest {
            parts = PlayingParts()
            silenced = 0
        }

        fun gets(audioId: Long) = parts.handOver(audioId) { silenced++ }

        test("the audio keeps its name until the player gets other audio, whatever is chosen or closed") {
            parts.choose(snowQueen)
            gets(parts.prepared(TALES, snowQueen))

            parts.choose(matchGirl)
            parts.heldAs(TALES) shouldBe snowQueen
            parts.chooseBook(TALES, atMs = 5)
            parts.heldAs(TALES) shouldBe snowQueen
            parts.clear()
            parts.heldAs(TALES) shouldBe snowQueen
            parts.loaded.value.shouldBeNull()

            gets(parts.prepared(TALES, null))
            parts.heldAs(TALES).shouldBeNull()
        }

        test("another book's audio is never the part") {
            gets(parts.prepared(TALES, snowQueen))
            parts.heldAs(NOVEL).shouldBeNull()
        }

        test("what sounds is silenced only when it goes by another name") {
            gets(parts.prepared(TALES, null))
            gets(parts.prepared(TALES, null))
            gets(parts.prepared(NOVEL, null))
            silenced shouldBe 0
            gets(parts.prepared(TALES, snowQueen))
            silenced shouldBe 1
            gets(parts.prepared(TALES, snowQueen))
            silenced shouldBe 1
            gets(parts.prepared(TALES, null))
            silenced shouldBe 2
        }

        test("audio that was never prepared here, or that landed already, changes nothing") {
            val landed = parts.prepared(TALES, snowQueen)
            gets(landed)
            gets(parts.prepared(TALES, matchGirl))
            [4_711L, landed].forEach(::gets)
            parts.heldAs(TALES) shouldBe matchGirl
            silenced shouldBe 2
        }

        test("what lands is what is loaded, unless the listener has chosen something since") {
            gets(parts.prepared(TALES, snowQueen))
            parts.of(TALES) shouldBe snowQueen

            val late = parts.prepared(TALES, matchGirl)
            parts.chooseBook(TALES, atMs = 5)
            gets(late)
            parts.of(TALES).shouldBeNull()
            parts.heldAs(TALES) shouldBe matchGirl
        }

        test("the choice gives way to what sounds, of the same book only") {
            gets(parts.prepared(TALES, snowQueen))
            parts.giveWay(TALES) shouldBe false
            parts.choose(matchGirl)
            parts.giveWay(NOVEL) shouldBe false
            parts.giveWay(TALES) shouldBe true
            parts.of(TALES) shouldBe snowQueen
        }

        test("a choice that hasn't reached the player stands whatever other devices' clocks say") {
            parts.chooseBook(TALES, atMs = 5)
            parts.isNewerChoice(TALES, savedAtMs = 1_000) shouldBe true
            gets(parts.prepared(TALES, null))
            parts.isNewerChoice(TALES, savedAtMs = 1_000) shouldBe false
            parts.isNewerChoice(TALES, savedAtMs = 5) shouldBe true
        }

        test("a part the app starts with doesn't replace what the listener chose") {
            parts.restore(snowQueen)
            parts.of(TALES) shouldBe snowQueen
            parts.chooseBook(TALES, atMs = 5)
            parts.restore(snowQueen)
            parts.of(TALES).shouldBeNull()
        }

        test("the player's audio goes on under another name, and is what was chosen") {
            gets(parts.prepared(TALES, snowQueen))
            parts.goOnAs(TALES, part = null, atMs = 5)
            parts.heldAs(TALES).shouldBeNull()
            parts.of(TALES).shouldBeNull()
            silenced shouldBe 1
        }
    })
