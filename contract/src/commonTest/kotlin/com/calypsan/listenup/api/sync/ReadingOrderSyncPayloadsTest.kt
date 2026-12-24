package com.calypsan.listenup.api.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ReadingOrderSyncPayloadsTest :
    FunSpec({
        test("an order round-trips") {
            val p = ReadingOrderSyncPayload("ro", "cosmere", "Ultimate Read Order", "simon", 3, 2, 1, null)
            contractJson.decodeFromString<ReadingOrderSyncPayload>(contractJson.encodeToString(p)) shouldBe p
        }

        test("a membership round-trips") {
            val p = ReadingOrderBookSyncPayload("m1", "ro", "b1", 4, 7, 2, 1, null)
            contractJson.decodeFromString<ReadingOrderBookSyncPayload>(contractJson.encodeToString(p)) shouldBe p
        }

        test("a follow round-trips, and a missing or unknown kind reads as SERIES") {
            val p = ReadingOrderFollowSyncPayload("u:s", "s", ReadingOrderChoiceKind.ORDER, "ro", 9, 2, 1, null)
            contractJson.decodeFromString<ReadingOrderFollowSyncPayload>(contractJson.encodeToString(p)) shouldBe p
            contractJson
                .decodeFromString<ReadingOrderFollowSyncPayload>(
                    """{"id":"u:s","seriesId":"s","revision":1,"updatedAt":1,"createdAt":1}""",
                ).choice shouldBe ReadingOrderChoiceKind.SERIES
            contractJson
                .decodeFromString<ReadingOrderFollowSyncPayload>(
                    """{"id":"u:s","seriesId":"s","choice":"CHRONOLOGICAL","revision":1,"updatedAt":1,"createdAt":1}""",
                ).choice shouldBe ReadingOrderChoiceKind.SERIES
        }

        test("a part round-trips, and one whose chapters were found says nothing about losing them") {
            val p =
                ReadingOrderPartSyncPayload(
                    id = "p1",
                    readingOrderId = "ro",
                    bookId = "tales",
                    position = 4,
                    name = "Glass Harbour",
                    first = ReadingOrderPartChapter(61, "Prologue", 1_000),
                    last = ReadingOrderPartChapter(82, "Epilogue", 9_000),
                    endMs = 10_000,
                    chaptersLost = true,
                    revision = 7,
                    updatedAt = 2,
                    createdAt = 1,
                )
            contractJson.decodeFromString<ReadingOrderPartSyncPayload>(contractJson.encodeToString(p)) shouldBe p
            contractJson
                .decodeFromString<ReadingOrderPartSyncPayload>(
                    contractJson.encodeToString(p).replace(""","chaptersLost":true""", ""),
                ).chaptersLost shouldBe false
        }

        test("a mark round-trips, and one without times has none") {
            val p = ReadingOrderPartMarkSyncPayload("u:p1", "p1", 5, 6, 9, 2, 1, null)
            contractJson.decodeFromString<ReadingOrderPartMarkSyncPayload>(contractJson.encodeToString(p)) shouldBe p
            contractJson.decodeFromString<ReadingOrderPartMarkSyncPayload>(
                """{"id":"u:p1","entryId":"p1","revision":9,"updatedAt":2,"createdAt":1}""",
            ) shouldBe p.copy(finishedAt = null, countsFrom = null)
        }

        test("the domain keys carry the wire names clients and server share") {
            SyncDomains.READING_ORDERS.name shouldBe "reading_orders"
            SyncDomains.READING_ORDER_BOOKS.name shouldBe "reading_order_books"
            SyncDomains.READING_ORDER_FOLLOWS.name shouldBe "reading_order_follows"
            SyncDomains.READING_ORDER_PARTS.name shouldBe "reading_order_parts"
            SyncDomains.READING_ORDER_PART_MARKS.name shouldBe "reading_order_part_marks"
        }
    })
