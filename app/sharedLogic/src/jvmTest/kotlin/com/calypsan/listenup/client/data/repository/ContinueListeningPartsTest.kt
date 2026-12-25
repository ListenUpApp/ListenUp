package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.partEntry
import com.calypsan.listenup.client.domain.readingorder.PartMark
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeBookRepository
import com.calypsan.listenup.client.test.fake.FakeReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

private const val MINUTE = 60_000L
private val STORY = ReadingOrderEntryId("story")

/** What Continue Listening makes of a place that was reached in one story of a collection an hour long. */
class ContinueListeningPartsTest :
    FunSpec({
        test("the part the reader is in is on the shelf, with its own progress") {
            withCollection {
                left(atMinute = 30)

                shelf().single().part shouldBe
                    BookPartInProgress(BookPart("story", "A Story"), percent = 50, remainingMs = 10 * MINUTE)
            }
        }

        test("a part of a finished book is there too") {
            withCollection {
                left(atMinute = 30, isFinished = true)

                shelf().single().bookId shouldBe "tales"
            }
        }

        test("a finished book is not there without a part") {
            withCollection {
                left(atMinute = 30, isFinished = true, entry = null)

                shelf().shouldBeEmpty()
            }
        }

        test("the collection leaves once the part is over, by its end or by hand") {
            withCollection {
                left(atMinute = 39)
                shelf().shouldBeEmpty()

                left(atMinute = 20)
                shelf().shouldBeEmpty()

                left(atMinute = 30)
                orders.partMarks.value = mapOf(STORY to PartMark(finishedAtMs = 1_000))
                shelf().shouldBeEmpty()
            }
        }

        test("a place in a part that is in no order any more is the book's again") {
            withCollection {
                left(atMinute = 30, entry = "removed")

                shelf().single().part.shouldBeNull()
            }
        }
    })

private class CollectionRig(
    private val db: ListenUpDatabase,
) {
    private val order =
        ReadingOrder(
            id = ReadingOrderId("order"),
            seriesId = SeriesId("saga"),
            name = "Order",
            createdBy = "maker",
            makerName = null,
            lastChangedAt = 0,
            entries = [partEntry("story", "tales", startMs = 20 * MINUTE, endMs = 40 * MINUTE, name = "A Story")],
        )
    val orders = FakeReadingOrderRepository().apply { readingOrders.value = ReadingOrders([order]) }
    private val books =
        FakeBookRepository().apply { setBooks([TestData.bookListItem(id = "tales", duration = 60 * MINUTE)]) }
    private val home =
        homeRepositoryOf(
            bookRepository = books,
            playbackPositionDao = db.playbackPositionDao(),
            readingOrderParts = orders,
        )

    suspend fun left(
        atMinute: Int,
        isFinished: Boolean = false,
        entry: String? = "story",
    ) = db.playbackPositionDao().save(
        PlaybackPositionEntity(
            bookId = BookId("tales"),
            positionMs = atMinute * MINUTE,
            playbackSpeed = 1f,
            updatedAt = 500,
            lastPlayedAt = 500,
            isFinished = isFinished,
            finishedAt = if (isFinished) 100 else null,
            readingOrderEntryId = entry,
        ),
    )

    suspend fun shelf() =
        home.observeContinueListening(limit = 10).first().map { it.shouldBeInstanceOf<ContinueListeningItem.Ready>().book }
}

private fun withCollection(block: suspend CollectionRig.() -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            CollectionRig(db).block()
        } finally {
            db.close()
        }
    }
