package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.partEntry
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** A series page in an order that holds parts of books, and books from outside the series. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesDetailPartsTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        test("every entry has a row: a book, a part of one, and a book from outside, numbered together") {
            runTest {
                val page = openPage("cosmere", mixed, guests = [dracula, carmilla], chapters = chapters)

                page.numbered.rows.map { it.number to it.title } shouldContainExactly
                    [1 to "elantris", 2 to "The Ferry", 3 to "dracula", 4 to "carmilla", 5 to "alloy"]
                page.numbered.total shouldBe 5
                page.numbered.rows.map { it.note } shouldContainExactly
                    [
                        null,
                        EntryNote.FromBook("warbreaker"),
                        EntryNote.OtherSeries("Night Tales", "4"),
                        EntryNote.OutsideThisSeries,
                        null,
                    ]
                page.numbered.rows[1].part shouldBe
                    OrderedPartUi("The Ferry", ShownChapters(2, 3), durationMs = 1_200_000, hasLostChapters = false)
                page.numbered.rows[1]
                    .book.id shouldBe BookId("warbreaker")
            }
        }

        test("a sub-series page keeps the full order's numbers, and leaves out books from outside") {
            runTest {
                val page = openPage("mistborn", mixed, guests = [dracula, carmilla], chapters = chapters)

                page.numbered.rows.map { it.number to it.title } shouldContainExactly [5 to "alloy"]
                page.numbered.total shouldBe 5
            }
        }

        test("a book is still offered below while the order has only some of its stories") {
            runTest {
                val some = openPage("cosmere", mixed, chapters = chapters)
                some.numbered.notInOrder.map { it.id.value } shouldContain "warbreaker"

                val all =
                    openPage(
                        "cosmere",
                        orderOf(
                            partEntry("first", "warbreaker", startMs = 0, endMs = 1_800_000),
                            partEntry("second", "warbreaker", startMs = 1_800_000, endMs = 3_600_000),
                        ),
                    )
                all.numbered.notInOrder.map { it.id.value } shouldNotContain "warbreaker"
            }
        }

        test("progress is of the entry, and a place in a part says nothing of its whole book") {
            runTest {
                val page =
                    openPage(
                        "cosmere",
                        orderOf(ferry, wholeBook("warbreaker"), wholeBook("alloy")),
                        chapters = chapters,
                    )
                page.ready.entryProgress.shouldBeEmpty()

                page.repository.partProgress.value =
                    mapOf(ferry.id to PartProgress.InProgress(positionMs = 900_000, percent = 25, remainingMs = 900_000))
                page.startPart("warbreaker", ferry.id.value)
                page.finish("alloy")
                advanceUntilIdle()

                page.ready.entryProgress shouldBe
                    mapOf(
                        "ferry" to EntryProgressUi.InProgress(percent = 25, fraction = 0.25f, remainingMs = 900_000),
                        "whole-alloy" to EntryProgressUi.Finished,
                    )
            }
        }

        test("Continue goes on with the part by its own name, then with the next entry") {
            runTest {
                val page = openPage("cosmere", orderOf(wholeBook("elantris"), ferry, wholeBook("alloy")), chapters = chapters)
                page.finish("elantris")
                advanceUntilIdle()

                page.ready.resumeBook.shouldNotBeNull().run {
                    title shouldBe "The Ferry"
                    part shouldBe BookPart("ferry", "The Ferry")
                    order shouldBe ResumeOrderUi("Mixed", number = 2, total = 3)
                    bookId shouldBe "warbreaker"
                }

                page.repository.partProgress.update { mapOf(ferry.id to PartProgress.Finished(1)) }
                advanceUntilIdle()

                page.ready.resumeBook.shouldNotBeNull().run {
                    title shouldBe "alloy"
                    part.shouldBeNull()
                }
            }
        }

        test("a part whose chapters are lost says so") {
            runTest {
                val page = openPage("cosmere", orderOf(ferry.copy(hasLostChapters = true)), chapters = chapters)

                page.numbered.rows
                    .single()
                    .part
                    .shouldNotBeNull()
                    .hasLostChapters shouldBe true
            }
        }
    })

private val chapters: Map<String, List<Chapter>> =
    mapOf(
        "warbreaker" to
            List(4) { Chapter(id = "$it", title = "Tale $it", duration = 600_000, startTime = it * 600_000L) },
    )

private val ferry =
    partEntry("ferry", "warbreaker", startMs = 600_000, endMs = 1_800_000, name = "The Ferry").copy(
        first = ReadingOrderPartChapter(number = 2, title = "Tale 1", startMs = 600_000),
        last = ReadingOrderPartChapter(number = 3, title = "Tale 2", startMs = 1_200_000),
    )

private val dracula =
    book("dracula", "night", null, 1897).copy(series = [BookSeries("night", "Night Tales", sequence = 4.0)])

private val carmilla = book("carmilla", "none", null, 1872).copy(series = [])

private fun wholeBook(id: String) = ReadingOrderEntry(ReadingOrderEntryId("whole-$id"), BookId(id))

private fun orderOf(vararg entries: ReadingOrderEntry): ReadingOrders {
    val order = order("mixed", "cosmere", "Mixed", "Jess").copy(entries = entries.toList())
    return ReadingOrders(
        orders = [order],
        choices = mapOf(SeriesId("cosmere") to order.choice),
        readableBooks = setOf(BookId("dracula"), BookId("carmilla")),
    )
}

private val mixed: ReadingOrders =
    orderOf(wholeBook("elantris"), ferry, wholeBook("dracula"), wholeBook("carmilla"), wholeBook("alloy"))
