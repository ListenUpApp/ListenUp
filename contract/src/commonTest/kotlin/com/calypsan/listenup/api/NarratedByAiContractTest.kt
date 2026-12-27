package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.match.BookCandidate
import com.calypsan.listenup.api.dto.match.BookCandidateKey
import com.calypsan.listenup.api.dto.match.ExternalRef
import com.calypsan.listenup.api.dto.match.FieldValue
import com.calypsan.listenup.api.dto.match.MatchTier
import com.calypsan.listenup.api.dto.match.YourCopy
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.domain.AiNarration
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

private val AI_BOOK =
    BookSyncPayload(
        id = "b1",
        libraryId = LibraryId("l"),
        folderId = FolderId("f"),
        title = "Dracula",
        sortTitle = null,
        subtitle = null,
        description = null,
        publishYear = null,
        publisher = null,
        language = null,
        isbn = null,
        asin = null,
        abridged = false,
        explicit = false,
        totalDuration = 1L,
        cover = null,
        rootRelPath = "Bram Stoker/Dracula",
        inode = null,
        scannedAt = 1L,
        contributors = [],
        series = [],
        audioFiles = [],
        chapters = [],
        revision = 1L,
        updatedAt = 1L,
        createdAt = 1L,
        deletedAt = null,
        narratedByAi = true,
    )

/** [value] as it arrives from a build like this one. */
private inline fun <reified T> sentAndReceived(value: T): T = contractJson.decodeFromString<T>(contractJson.encodeToString<T>(value))

/** [value] as a build that has never heard of narration by AI writes it, read by this one. */
private fun <T> fromOlderBuild(
    serializer: KSerializer<T>,
    value: T,
): T {
    val sent = contractJson.encodeToJsonElement(serializer, value).jsonObject
    return contractJson.decodeFromJsonElement(serializer, JsonObject(sent - "narratedByAi"))
}

/** The mark crosses versions both ways: an older build leaves it out, or gets one it has never heard of. */
class NarratedByAiContractTest :
    FunSpec({
        test("each message keeps the mark in a round trip") {
            sentAndReceived<BookSyncPayload>(AI_BOOK) shouldBe AI_BOOK
            val update = BookUpdate(narratedByAi = false)
            sentAndReceived<BookUpdate>(update) shouldBe update
            val people: FieldValue = FieldValue.People([AiNarration.VIRTUAL_VOICE], narratedByAi = true)
            sentAndReceived<FieldValue>(people) shouldBe people
        }

        test("a message from an older build reads as a book read by people") {
            fromOlderBuild(BookSyncPayload.serializer(), AI_BOOK) shouldBe AI_BOOK.copy(narratedByAi = false)
            fromOlderBuild(BookUpdate.serializer(), BookUpdate(title = "Dracula")) shouldBe BookUpdate(title = "Dracula")
            fromOlderBuild(YourCopy.serializer(), YOUR_COPY) shouldBe YOUR_COPY.copy(narratedByAi = false)
            fromOlderBuild(BookCandidate.serializer(), CANDIDATE) shouldBe CANDIDATE.copy(narratedByAi = false)
        }

        test("an older build reads a newer one's book, whose extra field it doesn't know") {
            // An older build sees the mark as a field it has no name for, as this one sees `laterField`.
            val sent = contractJson.encodeToJsonElement(BookSyncPayload.serializer(), AI_BOOK).jsonObject
            val newer = JsonObject(sent + ("laterField" to sent.getValue("narratedByAi")))
            contractJson.decodeFromJsonElement(BookSyncPayload.serializer(), newer) shouldBe AI_BOOK
        }

        test("an edit that doesn't touch the narrators sends nothing about AI to an older server") {
            contractJson.encodeToString(BookUpdate.serializer(), BookUpdate(title = "Dracula")) shouldNotContain
                "narratedByAi"
        }

        test("only Audible's own name for its AI voice counts, whatever its capitals and spaces") {
            [" Virtual Voice", "virtual voice", "VIRTUAL VOICE "].forEach { AiNarration.isVirtualVoice(it) shouldBe true }
            ["AI Voice Virtual Voice", "Virtual Voices", "Voice", "Al Voice", ""].forEach {
                AiNarration.isVirtualVoice(it) shouldBe false
            }
        }
    })

private val YOUR_COPY =
    YourCopy(
        durationMs = null,
        narrators = [AiNarration.VIRTUAL_VOICE],
        chapterCount = null,
        year = null,
        narratedByAi = true,
    )

private val CANDIDATE =
    BookCandidate(
        key = BookCandidateKey([ExternalRef("audible", "B1", "us")]),
        title = "Dracula",
        subtitle = null,
        authors = ["Bram Stoker"],
        narrators = [AiNarration.VIRTUAL_VOICE],
        durationMs = null,
        year = null,
        chapterCount = null,
        coverUrl = null,
        foundIn = [],
        tier = MatchTier.MAYBE,
        score = 0.0,
        isBest = false,
        isCurrentLink = false,
        reasons = [],
        narratedByAi = true,
    )
