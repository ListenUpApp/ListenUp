package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.client.domain.model.BookListItem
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
import kotlinx.coroutines.test.TestScope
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
                val page = openHarbour("harbour", mixed, guests = [dracula, carmilla], chapters = chapters)

                page.numbered.rows.map { it.number to it.title } shouldContainExactly
                    [1 to "salt-road", 2 to "The Ferry", 3 to "dracula", 4 to "carmilla", 5 to "glass-boats"]
                page.numbered.total shouldBe 5
                page.numbered.rows.map { it.note } shouldContainExactly
                    [
                        null,
                        EntryNote.FromBook("tide-tables"),
                        EntryNote.OtherSeries("Night Tales", "4"),
                        EntryNote.OutsideThisSeries,
                        null,
                    ]
                page.numbered.rows[1].part shouldBe
                    OrderedPartUi("The Ferry", ShownChapters(2, 3), durationMs = 1_200_000, hasLostChapters = false)
                page.numbered.rows[1]
                    .book.id shouldBe BookId("tide-tables")
            }
        }

        test("a sub-series page keeps the full order's numbers, and leaves out books from outside") {
            runTest {
                val page = openHarbour("lantern", mixed, guests = [dracula, carmilla], chapters = chapters)

                page.numbered.rows.map { it.number to it.title } shouldContainExactly [5 to "glass-boats"]
                page.numbered.total shouldBe 5
            }
        }

        test("a book is still offered below while the order has only some of its stories") {
            runTest {
                val some = openHarbour("harbour", mixed, chapters = chapters)
                some.numbered.notInOrder.map { it.id.value } shouldContain "tide-tables"

                val all =
                    openHarbour(
                        "harbour",
                        orderOf(
                            partEntry("first", "tide-tables", startMs = 0, endMs = 1_800_000),
                            partEntry("second", "tide-tables", startMs = 1_800_000, endMs = 3_600_000),
                        ),
                    )
                all.numbered.notInOrder.map { it.id.value } shouldNotContain "tide-tables"
            }
        }

        test("stories of one book are one book, on the page and in the menu, also while the order has only some of them") {
            runTest {
                val two =
                    orderOf(
                        partEntry("first", "tide-tables", startMs = 0, endMs = 900_000),
                        partEntry("second", "tide-tables", startMs = 900_000, endMs = 1_200_000),
                    )
                val page = openHarbour("harbour", two, chapters = chapters)

                page.ready.booksInOrder shouldBe 1
                page.numbered.booksHere shouldBe 1
                page.numbered.totalBooks shouldBe 1
                page.numbered.total shouldBe 2
                page.ready.order.featured
                    .shouldNotBeNull()
                    .run { booksHere to total } shouldBe (1 to 1)
            }
        }

        test("progress is of the entry, and a place in a part says nothing of its whole book") {
            runTest {
                val page =
                    openHarbour(
                        "harbour",
                        orderOf(ferry, wholeBook("tide-tables"), wholeBook("glass-boats")),
                        chapters = chapters,
                    )
                page.ready.entryProgress.shouldBeEmpty()

                page.repository.partProgress.value =
                    mapOf(ferry.id to PartProgress.InProgress(positionMs = 900_000, percent = 25, remainingMs = 900_000))
                page.startPart("tide-tables", ferry.id.value)
                page.finish("glass-boats")
                advanceUntilIdle()

                page.ready.entryProgress shouldBe
                    mapOf(
                        "ferry" to EntryProgressUi.InProgress(percent = 25, fraction = 0.25f, remainingMs = 900_000),
                        "whole-glass-boats" to EntryProgressUi.Finished,
                    )
            }
        }

        test("Continue goes on with the part by its own name, then with the next entry") {
            runTest {
                val page = openHarbour("harbour", orderOf(wholeBook("salt-road"), ferry, wholeBook("glass-boats")), chapters = chapters)
                page.finish("salt-road")
                advanceUntilIdle()

                page.ready.resumeBook.shouldNotBeNull().run {
                    title shouldBe "The Ferry"
                    part shouldBe BookPart("ferry", "The Ferry")
                    order shouldBe ResumeOrderUi("Mixed", number = 2, total = 3)
                    bookId shouldBe "tide-tables"
                }

                page.repository.partProgress.update { mapOf(ferry.id to PartProgress.Finished(1)) }
                advanceUntilIdle()

                page.ready.resumeBook.shouldNotBeNull().run {
                    title shouldBe "glass-boats"
                    part.shouldBeNull()
                }
            }
        }

        test("a part is started, not continued, until it is begun itself, whatever else of its book was heard") {
            runTest {
                val page = openHarbour("harbour", orderOf(ferry, wholeBook("glass-boats")), chapters = chapters)
                page.startPart("tide-tables", "another-part")
                advanceUntilIdle()
                page.ready.resumeBook
                    .shouldNotBeNull()
                    .hasStarted shouldBe false

                page.repository.partProgress.value =
                    mapOf(ferry.id to PartProgress.InProgress(positionMs = 900_000, percent = 25, remainingMs = 900_000))
                advanceUntilIdle()
                page.ready.resumeBook
                    .shouldNotBeNull()
                    .hasStarted shouldBe true

                page.repository.partProgress.value = mapOf(ferry.id to PartProgress.Finished(1))
                advanceUntilIdle()
                page.ready.resumeBook
                    .shouldNotBeNull()
                    .run { title to hasStarted } shouldBe ("glass-boats" to true)
            }
        }

        test("a part whose chapters are lost says so") {
            runTest {
                val page = openHarbour("harbour", orderOf(ferry.copy(hasLostChapters = true)), chapters = chapters)

                page.numbered.rows
                    .single()
                    .part
                    .shouldNotBeNull()
                    .hasLostChapters shouldBe true
            }
        }
    })

private fun TestScope.openHarbour(
    seriesId: String,
    readingOrders: ReadingOrders,
    guests: List<BookListItem> = [],
    chapters: Map<String, List<Chapter>> = emptyMap(),
): OpenPage =
    openPage(
        seriesId = seriesId,
        readingOrders = readingOrders,
        books = harbourLibrary,
        guests = guests,
        chapters = chapters,
        series = harbourSeries,
    )

private val chapters: Map<String, List<Chapter>> =
    mapOf(
        "tide-tables" to
            List(4) { Chapter(id = "$it", title = "Tale $it", duration = 600_000, startTime = it * 600_000L) },
    )

private val ferry =
    partEntry("ferry", "tide-tables", startMs = 600_000, endMs = 1_800_000, name = "The Ferry").copy(
        first = ReadingOrderPartChapter(number = 2, title = "Tale 1", startMs = 600_000),
        last = ReadingOrderPartChapter(number = 3, title = "Tale 2", startMs = 1_200_000),
    )

private val dracula =
    book("dracula", "night", null, 1897).copy(series = [BookSeries("night", "Night Tales", sequence = 4.0)])

private val carmilla = book("carmilla", "none", null, 1872).copy(series = [])

private fun wholeBook(id: String) = ReadingOrderEntry(ReadingOrderEntryId("whole-$id"), BookId(id))

private fun orderOf(vararg entries: ReadingOrderEntry): ReadingOrders {
    val order = order("mixed", "harbour", "Mixed", "Jess").copy(entries = entries.toList())
    return ReadingOrders(
        orders = [order],
        choices = mapOf(SeriesId("harbour") to order.choice),
        readableBooks = setOf(BookId("dracula"), BookId("carmilla")),
    )
}

private val mixed: ReadingOrders =
    orderOf(wholeBook("salt-road"), ferry, wholeBook("dracula"), wholeBook("carmilla"), wholeBook("glass-boats"))
