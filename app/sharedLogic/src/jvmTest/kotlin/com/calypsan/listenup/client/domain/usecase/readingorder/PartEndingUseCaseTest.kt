package com.calypsan.listenup.client.domain.usecase.readingorder

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private val warbreaker = BookId("warbreaker")

/** The end of a part over real Room, in a book of one hour told in two stories, or in three. */
class PartEndingUseCaseTest :
    FunSpec({
        test("the next entry is the one its order goes on with, a part or a book") {
            withStories {
                follow("cosmere", "mixed")
                ending("a")
                    .onward.next
                    ?.part
                    ?.id shouldBe ReadingOrderEntryId("b")
                finishPart("a")
                // The followed orders are shared: their first value may still be from before a was finished.
                val afterLast = ending("b") { it.onward.next?.bookId == BookId("alloy") }.onward.next.shouldNotBeNull()
                afterLast.part.shouldBeNull()
            }
        }

        test("an order that isn't followed names no next entry, but its parts still cover the book") {
            withStories {
                finishPart("b")
                ending("a") shouldBe PartEnding(Onward(), Onward(), PartEndingOffer.MarkBookFinished)
            }
        }

        test("the part that completes the book asks, wherever it is in the book") {
            withStories {
                ending("a").book shouldBe PartEndingOffer.KeepPlaying
                finishPart("a")
                ending("b").book shouldBe PartEndingOffer.MarkBookFinished
            }
            withStories {
                finishPart("b")
                ending("a").book shouldBe PartEndingOffer.MarkBookFinished
            }
        }

        test("an order is complete once all of it is heard, and only a followed one says so") {
            suspend fun UpNextRoomRig.twoStories() {
                seedCosmere()
                order("mixed", "cosmere")
                story("a", fromMin = 0, toMin = 30)
                story("b", fromMin = 30, toMin = 60)
            }
            withUpNextRig {
                twoStories()
                follow("cosmere", "mixed")
                ending("b").onward.completed.shouldBeNull()
                finishPart("a")
                // As above, the first value may still be from before a was finished.
                ending("b") { it.onward.completed != null }.onward.completed shouldBe "mixed"
            }
            withUpNextRig {
                twoStories()
                finishPart("a")
                ending("b").onward.completed.shouldBeNull()
            }
        }

        test("a story that is still to be heard asks nothing") {
            withUpNextRig {
                seedCosmere()
                order("mixed", "cosmere")
                story("a", fromMin = 0, toMin = 20)
                story("b", fromMin = 20, toMin = 40)
                story("c", fromMin = 40, toMin = 60)
                finishPart("a")
                ending("b", fromMin = 20, toMin = 40).book shouldBe PartEndingOffer.KeepPlaying
            }
        }

        test("the parts of another order don't count") {
            withStories {
                order("other", "cosmere")
                story("b-too", fromMin = 30, toMin = 60, order = "other")
                finishPart("b-too")
                ending("a").book shouldBe PartEndingOffer.KeepPlaying
            }
        }

        test("a book that is finished already isn't asked about, nor offered past its end") {
            withStories {
                finishPart("a")
                finish("warbreaker")
                ending("b").book.shouldBeNull()
                ending("a").book shouldBe PartEndingOffer.KeepPlaying
            }
        }

        test("the last story never offers to play on into the end credits") {
            withStories { ending("b").book.shouldBeNull() }
        }

        test("leaving the question settles it until the progress is discarded") {
            withStories {
                listen("warbreaker")
                finishPart("b")
                useCase().settle(warbreaker).shouldBeInstanceOf<AppResult.Success<Unit>>()
                ending("a").book shouldBe PartEndingOffer.KeepPlaying

                positions.discardProgress(warbreaker).shouldBeInstanceOf<AppResult.Success<Unit>>()
                ending("a").book shouldBe PartEndingOffer.MarkBookFinished
            }
        }

        test("yes finishes the book once, and doesn't ask again when it is started over") {
            withStories {
                listen("warbreaker")
                finishPart("b")
                useCase().markBookFinished(warbreaker, atMs = System.currentTimeMillis()).shouldBeInstanceOf<AppResult.Success<Unit>>()
                val row = db.playbackPositionDao().get(warbreaker).shouldNotBeNull()
                row.isFinished shouldBe true
                row.partsQuestionAt.shouldNotBeNull()

                positions.restartBook(warbreaker).shouldBeInstanceOf<AppResult.Success<Unit>>()
                finishPart("b")
                ending("a").book shouldBe PartEndingOffer.KeepPlaying
            }
        }
    })

private fun UpNextRoomRig.useCase() =
    PartEndingUseCase(
        readingOrders = readingOrders,
        observeFollowedReading = observeFollowedReading,
        positions = positions,
    )

private suspend fun UpNextRoomRig.ending(
    id: String,
    fromMin: Int = if (id == "a") 0 else 30,
    toMin: Int = if (id == "a") 30 else 60,
    awaited: (PartEnding) -> Boolean = { true },
): PartEnding =
    useCase()
        .observe(
            PlayingPart(
                entryId = ReadingOrderEntryId(id),
                bookId = warbreaker,
                name = id,
                startMs = fromMin * MINUTE,
                endMs = toMin * MINUTE,
                bookDurationMs = HOUR,
            ),
        ).first { awaited(it) }

private suspend fun UpNextRoomRig.finishPart(id: String) {
    readingOrders.markPartFinished(ReadingOrderEntryId(id)).shouldBeInstanceOf<AppResult.Success<*>>()
}

/** The order `mixed`: the stories a and b, the halves of `warbreaker`, and then the book `alloy`. */
private fun withStories(block: suspend UpNextRoomRig.() -> Unit) =
    withUpNextRig {
        seedCosmere()
        order("mixed", "cosmere")
        story("a", fromMin = 0, toMin = 30)
        story("b", fromMin = 30, toMin = 60)
        readingOrders
            .addBooks(ReadingOrderId("mixed"), [BookId("alloy")])
            .shouldBeInstanceOf<AppResult.Success<Int>>()
        block()
    }

private suspend fun UpNextRoomRig.story(
    id: String,
    fromMin: Int,
    toMin: Int,
    order: String = "mixed",
) = db.readingOrderPartDao().upsert(
    ReadingOrderPartEntity(
        id = id,
        readingOrderId = order,
        bookId = warbreaker.value,
        position = fromMin,
        name = "Story $id",
        firstNumber = 1,
        firstTitle = id,
        firstStartMs = fromMin * MINUTE,
        lastNumber = 1,
        lastTitle = id,
        lastStartMs = fromMin * MINUTE,
        endMs = toMin * MINUTE,
        revision = 1,
        createdAt = 1,
    ),
)
