package com.calypsan.listenup.api.dto

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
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
                ReadingOrderBookMutation.Reorder(readingOrderId = "ro", orderedEntryIds = ["e2", "e1"]),
            ].forEach { mutation ->
                contractJson.decodeFromString<ReadingOrderBookMutation>(
                    contractJson.encodeToString<ReadingOrderBookMutation>(mutation),
                ) shouldBe mutation
            }
        }

        test("membership mutations name entries by their entry id on the wire") {
            contractJson.encodeToString<ReadingOrderBookMutation>(
                ReadingOrderBookMutation.Remove(entryId = "e1", readingOrderId = "ro"),
            ) shouldBe """{"type":"ReadingOrderBookMutation.Remove","entryId":"e1","readingOrderId":"ro"}"""
            contractJson.encodeToString<ReadingOrderBookMutation>(
                ReadingOrderBookMutation.Reorder(readingOrderId = "ro", orderedEntryIds = ["e2", "e1"]),
            ) shouldBe """{"type":"ReadingOrderBookMutation.Reorder","readingOrderId":"ro","orderedEntryIds":["e2","e1"]}"""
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
