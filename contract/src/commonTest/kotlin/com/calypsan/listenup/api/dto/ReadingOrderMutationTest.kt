package com.calypsan.listenup.api.dto

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ReadingOrderMutationTest :
    FunSpec({
        test("every order mutation round-trips through the outbox encoding") {
            [
                ReadingOrderMutation.Create("cosmere", "URO"),
                ReadingOrderMutation.Rename("URO 2"),
                ReadingOrderMutation.Delete,
            ].forEach {
                contractJson.decodeFromString<ReadingOrderMutation>(contractJson.encodeToString<ReadingOrderMutation>(it)) shouldBe it
            }
        }

        test("every membership mutation round-trips") {
            [
                ReadingOrderBookMutation.Add(entryId = "e1", readingOrderId = "ro", bookId = "b1"),
                ReadingOrderBookMutation.Remove(entryId = "e1", readingOrderId = "ro"),
                ReadingOrderBookMutation.Remove(entryId = "e1", readingOrderId = "ro", replacedBy = ["p1", "p2"]),
                ReadingOrderBookMutation.Reorder(readingOrderId = "ro", orderedEntryIds = ["e2", "e1"]),
            ].forEach { mutation ->
                contractJson.decodeFromString<ReadingOrderBookMutation>(
                    contractJson.encodeToString<ReadingOrderBookMutation>(mutation),
                ) shouldBe mutation
            }
        }

        test("a removal queued before books could be split still reads") {
            contractJson.decodeFromString<ReadingOrderBookMutation>(
                """{"type":"ReadingOrderBookMutation.Remove","entryId":"e1","readingOrderId":"ro"}""",
            ) shouldBe ReadingOrderBookMutation.Remove(entryId = "e1", readingOrderId = "ro")
        }

        test("membership mutations name entries by their entry id on the wire") {
            contractJson.encodeToString<ReadingOrderBookMutation>(
                ReadingOrderBookMutation.Remove(entryId = "e1", readingOrderId = "ro"),
            ) shouldBe """{"type":"ReadingOrderBookMutation.Remove","entryId":"e1","readingOrderId":"ro"}"""
            contractJson.encodeToString<ReadingOrderBookMutation>(
                ReadingOrderBookMutation.Reorder(readingOrderId = "ro", orderedEntryIds = ["e2", "e1"]),
            ) shouldBe """{"type":"ReadingOrderBookMutation.Reorder","readingOrderId":"ro","orderedEntryIds":["e2","e1"]}"""
        }

        test("every part mutation round-trips, and so does a mark") {
            val part =
                ReadingOrderPart(
                    bookId = BookId("tales"),
                    name = "Glass Harbour",
                    first = ReadingOrderPartChapter(61, "Prologue", 1_000),
                    last = ReadingOrderPartChapter(82, "Epilogue", 9_000),
                )
            [
                ReadingOrderPartMutation.Add("p1", "ro", part),
                ReadingOrderPartMutation.Change("p1", "ro", part),
                ReadingOrderPartMutation.Remove("p1", "ro"),
                ReadingOrderPartMutation.Restore("p1", "ro"),
            ].forEach { mutation ->
                contractJson.decodeFromString<ReadingOrderPartMutation>(
                    contractJson.encodeToString<ReadingOrderPartMutation>(mutation),
                ) shouldBe mutation
            }
            val mark = ReadingOrderPartMarkMutation("p1", finishedAt = 5, countsFrom = 6)
            contractJson.decodeFromString<ReadingOrderPartMarkMutation>(contractJson.encodeToString(mark)) shouldBe mark
        }

        test("every follow mutation round-trips, and an unknown kind coerces to SERIES") {
            [
                ReadingOrderFollowMutation.Choose("mistborn", ReadingOrderChoiceKind.ORDER, "ro"),
                ReadingOrderFollowMutation.Choose("mistborn", ReadingOrderChoiceKind.PUBLICATION),
                ReadingOrderFollowMutation.Clear("mistborn"),
            ].forEach { mutation ->
                contractJson.decodeFromString<ReadingOrderFollowMutation>(
                    contractJson.encodeToString<ReadingOrderFollowMutation>(mutation),
                ) shouldBe mutation
            }
            contractJson.decodeFromString<ReadingOrderFollowMutation>(
                """{"type":"ReadingOrderFollowMutation.Choose","seriesId":"s","kind":"CHRONOLOGICAL"}""",
            ) shouldBe ReadingOrderFollowMutation.Choose("s", ReadingOrderChoiceKind.SERIES)
        }
    })
