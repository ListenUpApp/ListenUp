package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.TestData
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.presentation.seriesdetail.harbourLibrary
import com.calypsan.listenup.client.presentation.seriesdetail.harbourOrder
import com.calypsan.listenup.client.presentation.seriesdetail.harbourSeries
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** Books from outside the order's series, in the list of books to add. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingOrderEditorGuestsTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        test("the rest of the library is there only for a search") {
            runTest {
                val editor = openWithLibrary()
                editor.picker.restOfLibrary.shouldBeNull()

                editor.searches("winter")
                editor.picker.groups.shouldBeEmpty()
                editor.rest.books.map { it.book.id.value } shouldContainExactly ["winter"]
                editor.rest.books.single().run {
                    numberInOrder.shouldBeNull()
                    hasParts shouldBe true
                }

                editor.searches("no such book")
                editor.rest.books.shouldBeEmpty()

                editor.searches("  ")
                editor.picker.restOfLibrary.shouldBeNull()
            }
        }

        test("a book is found by the name of a story in it, in the series and outside it") {
            runTest {
                val editor = openWithLibrary()
                editor.searches("ferry")

                editor.picker.groups
                    .flatMap { it.books }
                    .map { it.book.id.value } shouldContainExactly ["north-pier"]
                editor.rest.books.map { it.book.id.value } shouldContainExactly ["winter"]
            }
        }

        test("a chosen book stays in sight without the search, and goes in behind those of the series") {
            runTest {
                val editor = openWithLibrary()
                editor.searches("winter")
                editor.viewModel.toggleBook("winter")
                editor.searches("")
                editor.viewModel.toggleBook("tide-tables")
                advanceUntilIdle()
                editor.rest.books
                    .single()
                    .isSelected shouldBe true
                editor.picker.selectedCount shouldBe 2

                editor.viewModel.addSelectedBooks()
                advanceUntilIdle()
                editor.stored.takeLast(2) shouldContainExactly ["tide-tables", "winter"]
                editor.listed.last() shouldBe "winter"

                editor.searches("winter")
                editor.rest.books.single().run {
                    numberInOrder shouldBe 6
                    isSelectable shouldBe false
                }
            }
        }

        test("a story of such a book goes in like one of the series") {
            runTest {
                val editor = openWithLibrary()
                backgroundScope.launch { editor.viewModel.partChooser.collect { } }
                editor.searches("winter")
                editor.sends(PartChooserEvent.OpenForBook("winter"))
                editor.sends(PartChooserEvent.PickChapter(0))
                editor.sends(PartChooserEvent.Done)
                editor.rest.books
                    .single()
                    .partNames shouldContainExactly ["The Ferry"]

                editor.viewModel.addSelectedBooks()
                advanceUntilIdle()
                editor.ready.rows.last().run {
                    title shouldBe "The Ferry"
                    book.id.value shouldBe "winter"
                }
            }
        }

        test("a server that takes no such books gives the reason in their place; the series still works") {
            runTest {
                val editor = openWithLibrary()
                val needsNewer = FeatureAvailability.NeedsNewerServer(neededVersion = "2.0", serverVersion = "1.0", isAdmin = false)
                editor.availabilities[ServerFeature.READING_ORDER_GUESTS] = needsNewer
                editor.searches("ferry")

                editor.rest shouldBe RestOfLibraryUi(needsNewer, [])
                editor.picker.groups
                    .flatMap { it.books }
                    .map { it.book.id.value } shouldContainExactly ["north-pier"]
            }
        }
    })

private val ferry = [Chapter(id = "1", title = "The Ferry", duration = 60_000L, startTime = 0L)]

/** An order of the harbour series, in a library that has "Winter Tales" too. */
private fun TestScope.openWithLibrary(): OpenEditor =
    openEditor(
        readingOrders = ReadingOrders([harbourOrder], readableBooks = setOf(BookId("winter"))),
        cosmere = harbourLibrary,
        series = harbourSeries,
        guests = [TestData.bookListItem(id = "winter", title = "Winter Tales")],
        chapters = mapOf("winter" to ferry, "north-pier" to ferry),
    ).also { it.orders.dividableBooks.value = setOf(BookId("winter")) }

private val OpenEditor.rest get() = picker.restOfLibrary.shouldNotBeNull()

private fun OpenEditor.searches(words: String) {
    viewModel.changeBookQuery(words)
    testScope.advanceUntilIdle()
}

private fun OpenEditor.sends(event: PartChooserEvent) {
    viewModel.onPartChooserEvent(event)
    testScope.advanceUntilIdle()
}
