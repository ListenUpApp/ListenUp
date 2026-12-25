package com.calypsan.listenup.client.domain.usecase.readingorder

import app.cash.turbine.test
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/** Home's Up next over real Room, in an order that has parts of books and a book from outside its series. */
class UpNextPartsRoomTest :
    FunSpec({
        test("marking a part as finished moves the card on, to the next part and then to a guest") {
            withUpNextRig {
                seedCosmere()
                series("elsewhere")
                book("guest", "elsewhere")
                order("mixed", "cosmere")
                part("a", position = 0)
                part("b", position = 1)
                readingOrders
                    .addBooks(ReadingOrderId("mixed"), [BookId("guest")])
                    .shouldBeInstanceOf<AppResult.Success<Int>>()
                follow("cosmere", "mixed")

                observeUpNext().test {
                    awaitItem().shouldBeEmpty()

                    readingOrders.markPartFinished(ReadingOrderEntryId("a")).shouldBeInstanceOf<AppResult.Success<*>>()
                    val next = awaitItem().single()
                    next.part shouldBe BookPart("b", "Story b")
                    next.number shouldBe 2
                    next.total shouldBe 3

                    readingOrders.markPartFinished(ReadingOrderEntryId("b")).shouldBeInstanceOf<AppResult.Success<*>>()
                    val guest = awaitItem().single()
                    guest.bookId shouldBe "guest"
                    guest.part shouldBe null
                    guest.seriesId shouldBe "cosmere"
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    })

/** Ten minutes of `warbreaker`, in the order `mixed`. */
private suspend fun UpNextRoomRig.part(
    id: String,
    position: Int,
) = db.readingOrderPartDao().upsert(
    ReadingOrderPartEntity(
        id = id,
        readingOrderId = "mixed",
        bookId = "warbreaker",
        position = position,
        name = "Story $id",
        firstNumber = position + 1,
        firstTitle = id,
        firstStartMs = position * TEN_MINUTES,
        lastNumber = position + 1,
        lastTitle = id,
        lastStartMs = position * TEN_MINUTES,
        endMs = (position + 1) * TEN_MINUTES,
        revision = 1,
        createdAt = 1,
    ),
)

private const val TEN_MINUTES = 600_000L
