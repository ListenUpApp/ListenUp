package com.calypsan.listenup.client.presentation.readingorder

import app.cash.turbine.test
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.presentation.seriesdetail.library
import com.calypsan.listenup.client.presentation.seriesdetail.order
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** The editor's list of books to add. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingOrderEditorAddBooksTest :
    FunSpec({
        beforeTest { Dispatchers.setMain(StandardTestDispatcher()) }
        afterTest { Dispatchers.resetMain() }

        test("the books are grouped as the series page groups them, those in the order marked with their place") {
            runTest {
                val picker = openEditor().picker

                picker.seriesName shouldBe "Cosmere"
                picker.groups.map { Triple(it.path, it.isAlsoIn, it.books.map { row -> row.book.id.value }) } shouldContainExactly
                    [
                        Triple(["Mistborn", "Mistborn Era 1"], false, ["final-empire", "well"]),
                        Triple(["Mistborn", "Mistborn Era 2"], false, ["alloy"]),
                        Triple(["Mistborn"], true, ["secret-history"]),
                        Triple(["Cosmere"], true, ["elantris", "warbreaker"]),
                    ]
                val rows = picker.groups.flatMap { it.books }.associateBy { it.book.id.value }
                rows.mapValues { it.value.numberInOrder }.filterValues { it != null } shouldBe
                    mapOf("elantris" to 1, "final-empire" to 2, "secret-history" to 3, "alloy" to 4)
                rows["final-empire"]?.isSelectable shouldBe false
                rows["well"]?.isSelectable shouldBe true
                rows["well"]?.sequence shouldBe "2"
            }
        }

        test("a series with no sub-series is one group with no heading") {
            runTest {
                val flat = order("ultimate", "era1", "Again", "Simon", "well")
                openEditor().ready.hasSubSeries shouldBe true
                val editor = openEditor(ReadingOrders([flat]))
                editor.ready.hasSubSeries shouldBe false
                val picker = editor.picker

                picker.groups.map { Triple(it.path, it.isAlsoIn, it.books.size) } shouldContainExactly
                    [Triple([], false, 2)]
            }
        }

        test("a book held for review is not on offer") {
            runTest {
                val picker = openEditor(held = setOf("warbreaker")).picker

                picker.groups
                    .last()
                    .books
                    .map { it.book.id.value } shouldContainExactly ["elantris"]
            }
        }

        test("a search keeps the matching books and what was chosen before it") {
            runTest {
                val editor = openEditor()
                editor.viewModel.toggleBook("warbreaker")
                editor.viewModel.changeBookQuery(" WELL ")
                advanceUntilIdle()

                editor.picker.query shouldBe " WELL "
                editor.picker.groups
                    .flatMap { it.books }
                    .map { it.book.id.value } shouldContainExactly ["well"]
                editor.picker.selectedCount shouldBe 1

                editor.viewModel.changeBookQuery("nothing like it")
                advanceUntilIdle()
                editor.picker.groups.shouldBeEmpty()
            }
        }

        test("chosen books go in at the end, in the order the list shows them, and the list starts afresh") {
            runTest {
                val editor = openEditor()
                editor.viewModel.toggleBook("warbreaker")
                editor.viewModel.toggleBook("well")
                editor.viewModel.toggleBook("elantris")
                advanceUntilIdle()
                editor.picker.selectedCount shouldBe 2

                editor.viewModel.events.test {
                    editor.viewModel.addSelectedBooks()
                    editor.viewModel.addSelectedBooks()
                    awaitItem() shouldBe ReadingOrderEditorEvent.BooksAdded(2)
                    advanceUntilIdle()
                    expectNoEvents()
                }

                editor.listed shouldContainExactly
                    ["elantris", "final-empire", "secret-history", "alloy", "well", "warbreaker"]
                editor.picker.selectedCount shouldBe 0
            }
        }

        test("a book in two sub-series is listed, counted and added once") {
            runTest {
                val inBoth =
                    library.map { book ->
                        if (book.id.value == "well") {
                            book.copy(series = book.series + BookSeries("era2", "Mistborn Era 2", sequence = 2.0))
                        } else {
                            book
                        }
                    }
                val editor = openEditor(cosmere = inBoth)
                editor.viewModel.toggleBook("well")
                advanceUntilIdle()

                editor.picker.groups.sumOf { group -> group.books.count { it.isSelected } } shouldBe 1
                editor.picker.selectedCount shouldBe 1

                editor.viewModel.addSelectedBooks()
                advanceUntilIdle()
                editor.listed shouldContainExactly ["elantris", "final-empire", "secret-history", "alloy", "well"]
            }
        }

        test("a book can be unchosen, and closing the list forgets the search and the choice") {
            runTest {
                val editor = openEditor()
                editor.viewModel.toggleBook("well")
                editor.viewModel.toggleBook("warbreaker")
                editor.viewModel.toggleBook("well")
                advanceUntilIdle()
                editor.picker.groups
                    .flatMap { it.books }
                    .filter { it.isSelected }
                    .map { it.book.id.value } shouldContainExactly ["warbreaker"]

                editor.viewModel.changeBookQuery("war")
                editor.viewModel.clearBookPicker()
                advanceUntilIdle()
                editor.picker.query shouldBe ""
                editor.picker.selectedCount shouldBe 0
            }
        }

        test("books chosen before the list closed are added, even if a move was still being saved") {
            runTest {
                val editor = openEditor()
                val saving = CompletableDeferred<Unit>()
                editor.writes.beforeWriting = { saving.await() }
                editor.viewModel.moveToTop("ultimate-3")
                editor.viewModel.toggleBook("well")

                editor.viewModel.addSelectedBooks()
                editor.viewModel.clearBookPicker()
                saving.complete(Unit)
                advanceUntilIdle()

                editor.stored shouldContainExactly ["alloy", "elantris", "final-empire", "secret-history", "well"]
            }
        }

        test("books that can't be added stay chosen, and the reason is reported") {
            runTest {
                val editor = openEditor()
                val held = BookError.HeldForReview()
                editor.viewModel.toggleBook("well")
                editor.viewModel.changeBookQuery("we")
                editor.failWith(held)

                editor.errorBus.errors.test {
                    editor.viewModel.addSelectedBooks()
                    awaitItem() shouldBe held
                }
                advanceUntilIdle()

                editor.picker.selectedCount shouldBe 1
                editor.picker.query shouldBe "we"
                editor.stored.size shouldBe 4
            }
        }
    })
