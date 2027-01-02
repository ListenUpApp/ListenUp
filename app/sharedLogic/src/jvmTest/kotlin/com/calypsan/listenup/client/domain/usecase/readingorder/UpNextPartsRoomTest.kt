package com.calypsan.listenup.client.domain.usecase.readingorder

import app.cash.turbine.test
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first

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

        test("a story left halfway is up next once another story of its book took its place on the shelf") {
            withUpNextRig {
                seedStories()
                hear("warbreaker", fromMs = 0, toMs = 6 * MINUTE, entry = "a")
                shelf() shouldBe ["Story a"]
                upNext() shouldBe []

                // Ten seconds of the other story don't start it, but the book's place is in it from then on.
                hear("warbreaker", fromMs = TEN_MINUTES, toMs = TEN_MINUTES + 10_000, entry = "b", at = LATER)
                shelf() shouldBe []
                upNext() shouldBe ["Story a"]

                // The player holds the other story, paused after those ten seconds.
                loadedBook.loaded.value =
                    LoadedBook.Loaded("warbreaker", isPlaying = false, isFinished = false, part = ReadingOrderEntryId("b"))
                upNext() shouldBe ["Story a"]
            }
        }

        test("a story left halfway is up next while a finished one of its book was the last one played") {
            withUpNextRig {
                seedStories()
                hear("warbreaker", fromMs = 0, toMs = 6 * MINUTE, entry = "a")
                hear("warbreaker", fromMs = TEN_MINUTES, toMs = 2 * TEN_MINUTES, entry = "b", at = LATER)

                shelf() shouldBe []
                upNext() shouldBe ["Story a"]
            }
        }

        test("a story left halfway says how far through it they are, and one not begun says nothing") {
            withUpNextRig {
                seedStories()
                hear("warbreaker", fromMs = 0, toMs = 6 * MINUTE, entry = "a")
                hear("warbreaker", fromMs = TEN_MINUTES, toMs = TEN_MINUTES + 10_000, entry = "b", at = LATER)
                val story = BookPart("a", "Story a")
                upNextCards().map { it.inProgress } shouldBe
                    [BookPartInProgress(story, percent = 60, remainingMs = 4 * MINUTE)]

                readingOrders.markPartFinished(ReadingOrderEntryId("a")).shouldBeInstanceOf<AppResult.Success<*>>()
                upNextCards().map { it.part?.name to it.inProgress } shouldBe ["Story b" to null]
            }
        }

        test("a story on the shelf isn't up next too, also as an entry of another order or as its book") {
            withUpNextRig {
                seedStories()
                order("other", "mistborn", "alloy")
                part("a-too", position = 0, order = "other")
                follow("mistborn", "other")
                finish("alloy")
                hear("warbreaker", fromMs = 0, toMs = 6 * MINUTE, entry = "a")
                shelf() shouldBe ["Story a"]
                upNext() shouldBe []

                hear("warbreaker", fromMs = 0, toMs = 6 * MINUTE, at = LATER)
                shelf() shouldBe ["warbreaker"]
                upNext() shouldBe []
            }
        }
    })

/** The stories a and b of `warbreaker` in the order `mixed`, which is followed. */
private suspend fun UpNextRoomRig.seedStories() {
    seedCosmere()
    order("mixed", "cosmere")
    part("a", position = 0)
    part("b", position = 1)
    follow("cosmere", "mixed")
}

private suspend fun UpNextRoomRig.shelf(): List<String> =
    home
        .getContinueListening(10)
        .shouldBeInstanceOf<AppResult.Success<List<ContinueListeningBook>>>()
        .data
        .map { it.part?.run { part.name } ?: it.bookId }

private suspend fun UpNextRoomRig.upNextCards(): List<UpNextCard> = upNextOver(freshReading())().first()

private suspend fun UpNextRoomRig.upNext(): List<String> = upNextCards().map { it.part?.name ?: it.bookId }

/** Ten minutes of `warbreaker`, in [order]. */
private suspend fun UpNextRoomRig.part(
    id: String,
    position: Int,
    order: String = "mixed",
) = db.readingOrderPartDao().upsert(
    ReadingOrderPartEntity(
        id = id,
        readingOrderId = order,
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

private const val MINUTE = 60_000L
private const val TEN_MINUTES = 10 * MINUTE

/** After anything heard first. */
private const val LATER = 24 * 60 * MINUTE
