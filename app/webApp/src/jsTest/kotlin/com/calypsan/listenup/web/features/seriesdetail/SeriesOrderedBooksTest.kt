package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesCrumb
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.features.seriesdetail.CosmereOrders.beforeStarting
import com.calypsan.listenup.web.features.seriesdetail.CosmereOrders.withNumbered
import com.calypsan.listenup.web.inProgressAt
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList

/**
 * The series page's books in each order it can be read in, what the page says about that order, and the Continue
 * button that walks it.
 */
class SeriesOrderedBooksTest :
    FunSpec({
        val mounts = MountRegistry()
        afterTest { mounts.disposeAll() }

        val openedBooks = mutableListOf<String>()
        val openedSeries = mutableListOf<String>()
        var foldToggles = 0
        beforeTest {
            openedBooks.clear()
            openedSeries.clear()
            foldToggles = 0
        }

        fun page(state: SeriesDetailUiState): HTMLElement =
            mounts.mount {
                testSeriesDetailPage(
                    state = state,
                    onOpenBook = { openedBooks += it },
                    onOpenSeries = { openedSeries += it },
                    onToggleNotInOrder = { foldToggles++ },
                )
            }

        fun HTMLElement.texts(selector: String) = querySelectorAll(selector).asList().map { it.textContent.orEmpty().trim() }

        fun HTMLElement.source() = querySelector(".sd-ord-src")?.textContent.orEmpty()

        // --- the lists ---

        test("Series order keeps the grouped page, with no order line") {
            val root = page(CosmereOrders.offered())

            root.texts(".sd-group-t") shouldContainExactly ["Mistborn", "Mistborn Era 1", "Elantris", "Also in Cosmere"]
            root.querySelector(".sd-ord-src") shouldBe null
        }

        test("Publication order is one list, each book beside its year, undated ones saying so") {
            val root = page(CosmereOrders.publication())

            root.texts("ol.sd-books .sd-book-t") shouldContainExactly ["Elantris", "The Final Empire", "Warbreaker"]
            root.texts("ol.sd-books .sd-year") shouldContainExactly ["2005", "2006", "No date"]
            root.querySelector(".sd-group-h") shouldBe null
        }

        test("a made order lists its books by their place in it") {
            val root = page(CosmereOrders.ultimate())

            root.texts("ol.sd-books .sd-num") shouldContainExactly ["1", "2", "3", "4"]
            root.texts("ol.sd-books .sd-book-t") shouldContainExactly
                ["Elantris", "The Final Empire", "Warbreaker", "The Hero of Ages"]
        }

        test("each line says where the book sits: its series and number, Also in, or the series alone") {
            val root = page(CosmereOrders.ultimate())

            root.texts("ol.sd-books .sd-book-sub") shouldContainExactly
                ["Elantris", "Mistborn Era 1 · Book 1", "Also in Cosmere", "Mistborn Era 1 · Book 3 · 40%"]
        }

        test("a row opens its book") {
            val root = page(CosmereOrders.ultimate())

            (root.querySelectorAll("ol.sd-books .sd-book").item(3) as HTMLElement).click()

            openedBooks shouldBe ["ha"]
        }

        test("the next place is marked, and an unstarted one says Up next in words") {
            val root = page(CosmereOrders.ultimate().beforeStarting())

            val next = root.querySelectorAll(".sd-book.is-next").asList().map { it as HTMLElement }
            next.size shouldBe 1
            next.single().getAttribute("aria-current") shouldBe "true"
            next.single().texts(".sd-book-sub") shouldBe ["Mistborn Era 1 · Book 3 · Up next"]
        }

        test("a book the order holds twice is listed twice, and only the place Continue resumes is next") {
            val root = page(CosmereOrders.heldTwice())

            root.texts("ol.sd-books .sd-num") shouldContainExactly ["1", "2", "3", "4", "9"]
            root.texts(".sd-book.is-next .sd-num") shouldContainExactly ["9"]
        }

        test("a place that moves keeps its own row: rows follow the entry, not the book") {
            var state by mutableStateOf(CosmereOrders.heldTwice())
            val root = mounts.mount { testSeriesDetailPage(state = state) }
            val before = root.querySelectorAll("ol.sd-books .sd-book").asList()

            state = state.withNumbered { copy(rows = rows.reversed()) }
            awaitFrame()

            root.querySelectorAll("ol.sd-books .sd-book").asList() shouldContainExactly before.reversed()
        }

        // --- not in this order ---

        test("the books outside the order are folded, counted and named") {
            val root = page(CosmereOrders.ultimate())

            val heading = root.querySelector(".sd-outside h3 button") as HTMLElement
            heading.textContent.orEmpty().trim() shouldBe "Not in this order"
            heading.getAttribute("aria-expanded") shouldBe "false"
            root.texts(".sd-outside .sd-group-m") shouldBe ["1 book · The Well of Ascension"]
            root.querySelectorAll(".sd-outside .sd-book").length shouldBe 0

            heading.click()

            foldToggles shouldBe 1
        }

        test("unfolded, the books are listed without a number and the heading keeps focus") {
            var state by mutableStateOf(CosmereOrders.ultimate())
            val root =
                mounts.mount {
                    testSeriesDetailPage(
                        state = state,
                        onToggleNotInOrder = { state = state.withNumbered { copy(isNotInOrderCollapsed = false) } },
                    )
                }
            val heading = root.querySelector(".sd-outside h3 button") as HTMLElement
            heading.focus()
            heading.click()
            awaitFrame()

            heading.getAttribute("aria-expanded") shouldBe "true"
            document.activeElement shouldBe heading
            root.texts(".sd-outside .sd-group-m") shouldBe ["1 book"]
            root.texts(".sd-outside .sd-book-t") shouldBe ["The Well of Ascension"]
            root.texts(".sd-outside .sd-num").shouldBeEmpty()
        }

        test("the next book says Up next outside the order too, until it is begun") {
            val unfolded = CosmereOrders.pastTheOrder().withNumbered { copy(isNotInOrderCollapsed = false) }
            val next = page(unfolded).querySelector(".sd-outside .sd-book.is-next") as HTMLElement
            next.textContent.orEmpty() shouldContain "The Well of Ascension"
            next.texts(".sd-book-sub").single() shouldEndWith " · Up next"

            val begun = page(unfolded.copy(bookProgress = mapOf(BookId("wa") to inProgressAt(0.1f))))
            begun.texts(".sd-outside .sd-book.is-next .sd-book-sub").single() shouldEndWith " · 10%"
        }

        test("an order that holds the whole page has no such group") {
            val root = page(CosmereOrders.ultimate().withNumbered { copy(notInOrder = []) })

            root.querySelector(".sd-outside") shouldBe null
        }

        // --- whose order it is ---

        test("the page's own order says who made it and how much of the page it covers") {
            page(CosmereOrders.ultimate()).source() shouldBe "By Simon · 4 of 5 books"
            page(CosmereOrders.ultimate().withNumbered { copy(notInOrder = []) }).source() shouldBe "By Simon · 5 books"
        }

        test("an order that holds only one book, of the series or from outside it, says so") {
            val page = CosmereOrders.ultimate()

            fun sourceOfOnly(book: BookListItem) =
                page(
                    page.withNumbered {
                        copy(rows = [rows[0].copy(book = book)], total = 1, totalBooks = 1, notInOrder = page.books)
                    },
                ).source()

            sourceOfOnly(page.books[0]) shouldBe "By Simon · 1 of 5 books"
            sourceOfOnly(page.books[0].copy(id = BookId("outside"))) shouldBe "By Simon · 1 book"
        }

        test("the page's own empty order says so, and lists nothing") {
            val root = page(CosmereOrders.ultimate().withNumbered { copy(rows = [], total = 0, totalBooks = 0) })

            root.source() shouldBe "By Simon · No books in this order yet"
            root.querySelector("ol.sd-books") shouldBe null
        }

        test("an order from above says how much of it is here and links to the whole of it") {
            val root = page(CosmereOrders.eraOne())

            root.source() shouldContain
                "2 of its 12 books are in Mistborn Era 1. Numbers are their places in the full order."
            val link = root.querySelector(".sd-ord-src a") as HTMLElement
            link.textContent shouldBe "See the full order on Cosmere"
            link.getAttribute("href") shouldBe "/series/cosmere"
            link.click()

            openedSeries shouldBe ["cosmere"]
        }

        test("one book of it, or all of it, is worded as such") {
            val one = CosmereOrders.eraOne().withNumbered { copy(rows = rows.take(1)) }
            page(one).source() shouldContain
                "1 of its 12 books is in Mistborn Era 1. The number is its place in the full order."

            page(CosmereOrders.eraOne().withNumbered { copy(total = 2, totalBooks = 2) }).source() shouldContain
                "All of its books are in Mistborn Era 1."
        }

        test("a book the order holds twice is one of the books that are here") {
            val twice = CosmereOrders.eraOne().withNumbered { copy(rows = rows + rows[0].copy(entryId = "again", number = 7)) }

            page(twice).source() shouldContain "2 of its 12 books are in Mistborn Era 1."
        }

        test("an empty order from above never claims all of its books are here") {
            val source = page(CosmereOrders.eraOne().withNumbered { copy(rows = [], total = 0, totalBooks = 0) }).source()

            source shouldContain "No books in this order yet"
            source shouldNotContain "All of its books"
        }

        test("the series followed is named only when the order's own line does not name it") {
            page(CosmereOrders.eraOne()).source() shouldNotContain "Following on"

            val followingMistborn = page(CosmereOrders.eraOne(inheritedFrom = SeriesCrumb("mistborn", "Mistborn")))
            followingMistborn.texts(".sd-ord-src p").first() shouldBe "Following on Mistborn"
            followingMistborn.texts(".sd-ord-src a") shouldBe ["See the full order on Cosmere"]
        }

        test("a built-in order followed from above says where") {
            val publication = CosmereOrders.publication()
            val root = page(publication.copy(order = publication.order.copy(inheritedFrom = SeriesCrumb("all", "All of it"))))

            root.source() shouldBe "Following on All of it"
        }

        // --- Continue ---

        test("Continue names the book and its place in the order") {
            val root = page(CosmereOrders.ultimate())

            root.texts(".sd-actions button") shouldBe ["Continue The Hero of Ages"]
            root.texts(".sd-resume-where") shouldBe ["Ultimate Read Order · 4 of 12"]
        }

        test("a flat page names the book and its place too, once it follows an order") {
            val root = page(CosmereOrders.eraOne())

            root.texts(".sd-actions button") shouldBe ["Continue The Hero of Ages"]
            root.texts(".sd-resume-where") shouldBe ["Ultimate Read Order · 4 of 12"]
        }

        test("a flat page past the end of its order still names the book, over its place in the series") {
            val past = CosmereOrders.pastTheOrder()
            val root = page(childEra1().copy(order = past.order, resumeTarget = past.resumeTarget, resumeBook = past.resumeBook))

            root.texts(".sd-actions button") shouldBe ["Continue The Well of Ascension"]
            root.texts(".sd-resume-where") shouldBe ["Mistborn Era 1 · Book 2"]
        }

        // --- who is offered a choice ---

        test("a series of one book offers no orders until someone makes one") {
            val one = readySeries(books = [seriesBook("b1", "The Way of Kings", 1.0)])
            page(one).querySelector(".sd-ord-btn") shouldBe null

            val group = CosmereOrders.cosmereGroup([CosmereOrders.option("ultimate", CosmereOrders.ULTIMATE)])
            page(one.copy(order = SeriesOrderUi(selected = SeriesOrderChoiceUi.Series, groups = [group])))
                .texts(".sd-ord-btn") shouldBe ["Order: Series order"]
        }
    })
