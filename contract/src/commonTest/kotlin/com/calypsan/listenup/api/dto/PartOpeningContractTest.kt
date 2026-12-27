package com.calypsan.listenup.api.dto

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.sync.BookChapterPayload
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain

private val HARBOUR = ChapterInput(id = "c1", title = "Harbour", startTime = 0, duration = 10, partTitle = "Part One")

class PartOpeningContractTest :
    FunSpec({
        test("a choice is stored, Automatic included") {
            val stored = mapOf("c1" to PartOpening.MERGED)

            HARBOUR.copy(partOpening = PartOpening.SEPARATE).partOpeningOver(stored) shouldBe PartOpening.SEPARATE
            HARBOUR.copy(partOpening = PartOpening.AUTOMATIC).partOpeningOver(stored) shouldBe PartOpening.AUTOMATIC
        }

        test("an edit that says nothing keeps the choice of that chapter, and only of that one") {
            HARBOUR.partOpeningOver(mapOf("c1" to PartOpening.MERGED)) shouldBe PartOpening.MERGED
            HARBOUR.partOpeningOver(mapOf("c2" to PartOpening.MERGED)) shouldBe PartOpening.AUTOMATIC
        }

        test("a chapter that opens no part has nothing to choose") {
            val plain = HARBOUR.copy(partTitle = null)

            plain.partOpeningOver(mapOf("c1" to PartOpening.MERGED)) shouldBe PartOpening.AUTOMATIC
            plain.copy(partOpening = PartOpening.MERGED).partOpeningOver(emptyMap()) shouldBe PartOpening.AUTOMATIC
        }

        test("a synced chapter carries a choice, and leaves Automatic out") {
            val chapter = BookChapterPayload(id = "c1", title = "Harbour", duration = 10, startTime = 0, partTitle = "Part One")
            val merged = chapter.copy(partOpening = PartOpening.MERGED)

            contractJson.decodeFromString<BookChapterPayload>(contractJson.encodeToString(merged)) shouldBe merged
            contractJson.encodeToString(chapter) shouldNotContain "partOpening"
            contractJson.decodeFromString<BookChapterPayload>(contractJson.encodeToString(chapter)) shouldBe chapter
        }

        test("a value from a newer version reads as Automatic in a synced chapter, and as nothing said in an edit") {
            contractJson
                .decodeFromString<BookChapterPayload>(
                    """{"id":"c1","title":"Harbour","duration":10,"startTime":0,"partTitle":"Part One","partOpening":"FOLDED"}""",
                ).partOpening shouldBe PartOpening.AUTOMATIC
            contractJson
                .decodeFromString<ChapterInput>(
                    """{"id":"c1","title":"Harbour","duration":10,"startTime":0,"partTitle":"Part One","partOpening":"FOLDED"}""",
                ).partOpening shouldBe null
        }
    })
