package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.RestOfLibraryUi
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.nav.Routes
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
import org.w3c.dom.EventInit

/** "Add books": finding books, choosing them, and adding them at the end. */
class AddBooksPanelTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        fun OpenEditor.book(title: String): HTMLElement = findAll(".ro-book").first { it.textContent.orEmpty().startsWith(title) }

        fun OpenEditor.add(): HTMLElement = find(".ro-add-go")

        test("the books stand under their series' path, and the series' own under Also in") {
            frames.onEditor {
                findAll(".ro-add [role=group]").map { it.getAttribute("aria-label") } shouldContainExactly
                    [
                        "Mistborn › Mistborn Era 1",
                        "Mistborn › Mistborn Era 2",
                        "The Stormlight Archive",
                        "Also in Cosmere",
                    ]
                findAll("h2").map { it.textContent } shouldContain "Add books"
            }
        }

        test("a series with no sub-series heads its books with its own name") {
            val flat = cosmereBooks().let { it.copy(seriesName = "Lantern Coast", groups = [it.groups.first().copy(path = [])]) }
            frames.onEditor(FakeOrderEditor(books = flat)) {
                findAll(".ro-add-h").single().textContent shouldBe "From Lantern Coast"
                findAll(".ro-add [role=group]").single().getAttribute("aria-label") shouldBe "From Lantern Coast"
            }
        }

        test("a book in the order says its place and cannot be chosen") {
            frames.onEditor {
                val row = book("The Final Empire")
                row.textContent shouldBe "The Final EmpireIn the order · 2"
                row.getAttribute("aria-checked") shouldBe "true"
                row.getAttribute("aria-disabled") shouldBe "true"
                click(row)
                editor.calls.shouldBeEmpty()
            }
        }

        test("choosing a book says it goes at the end") {
            frames.onEditor {
                book("Secret History").textContent shouldBe "Secret HistoryBook 3.5"
                book("Secret History").getAttribute("aria-checked") shouldBe "false"
                click(book("Secret History"))
                editor.calls shouldContainExactly ["toggle:sh"]

                editor.addBooks.value = cosmereBooks(isSecretHistoryChosen = true)
                settle()
                book("Secret History").textContent shouldBe "Secret HistoryBook 3.5 · will be added at the end"
                book("Secret History").getAttribute("aria-checked") shouldBe "true"
                book("The Emperor's Soul").textContent shouldBe "The Emperor's Soul"
            }
        }

        test("the button counts what it adds, and is off at nothing") {
            frames.onEditor {
                add().textContent shouldBe "Add"
                add().getAttribute("aria-disabled") shouldBe "true"
                click(add())
                editor.calls.shouldBeEmpty()

                editor.addBooks.value = cosmereBooks(isSecretHistoryChosen = true)
                settle()
                add().textContent shouldBe "Add 1 book"
                editor.addBooks.value = cosmereBooks(isSecretHistoryChosen = true).copy(selectedCount = 3)
                settle()
                add().textContent shouldBe "Add 3 books"
                click(add())
                editor.calls shouldContainExactly ["addBooks"]
            }
        }

        test("adding says how many went in, and keeps focus on the button") {
            frames.onEditor(FakeOrderEditor(books = cosmereBooks(isSecretHistoryChosen = true))) {
                click(add())
                editor.addBooks.value = cosmereBooks()
                val _ = editor.events.trySend(ReadingOrderEditorEvent.BooksAdded(1))
                settle()
                toasts.messages.map { it.text } shouldContainExactly ["Added 1 book"]
                focused() shouldBe add()

                val _ = editor.events.trySend(ReadingOrderEditorEvent.BooksAdded(4))
                settle()
                toasts.messages.last().text shouldBe "Added 4 books"
            }
        }

        test("the search is sent as typed, and says when nothing matches") {
            frames.onEditor {
                val search = find("[aria-label='Search your library']") as HTMLInputElement
                search.placeholder shouldBe "Search your library"
                find(".ro-add").textContent.orEmpty() shouldNotContain "No books match that search."
                search.value = "dune"
                val _ = search.dispatchEvent(Event("input", EventInit(bubbles = true)))
                editor.calls shouldContainExactly ["query:dune"]

                editor.addBooks.value = cosmereBooks().copy(query = "dune", groups = [])
                settle()
                find(".ro-add").textContent.orEmpty() shouldContain "No books match that search."
                // The same field: typing is never interrupted by what it finds.
                find("[aria-label='Search your library']") shouldBe search
            }
        }

        test("a search finds books outside the series too, and says who wrote them") {
            val found = AddableBookUi(LanternCoast.harbour, null, null, isSelected = false)
            frames.onEditor {
                editor.addBooks.value =
                    cosmereBooks().copy(
                        query = "wall",
                        groups = [],
                        restOfLibrary = RestOfLibraryUi(FeatureAvailability.Available, [found]),
                    )
                settle()
                findAll(".ro-add [role=group]").map { it.getAttribute("aria-label") } shouldContainExactly
                    ["From the rest of your library"]
                find(".ro-add").textContent.orEmpty() shouldNotContain "No books match that search."
                book("The Harbour Wall").textContent shouldBe "The Harbour WallMara Quill · 45h 0m"
                click(book("The Harbour Wall"))
                editor.calls shouldContainExactly ["toggle:lc1"]
            }
        }

        test("until the books are known there is nothing to choose") {
            frames.onEditor(FakeOrderEditor(books = AddBooksUiState.Loading)) {
                findAll(".ro-book").shouldBeEmpty()
                findAll("h2").map { it.textContent } shouldContain "Add books"
            }
        }

        test("leaving forgets what was searched for and chosen") {
            frames.onEditor {
                router.navigate(Routes.library)
                settle()
                editor.calls shouldContainExactly ["clearBooks"]
            }
        }

        test("adding books the order already had says nothing") {
            frames.onEditor {
                val _ = editor.events.trySend(ReadingOrderEditorEvent.BooksAdded(0))
                settle()
                toasts.messages.shouldBeEmpty()

                val _ = editor.events.trySend(ReadingOrderEditorEvent.BooksAdded(1))
                settle()
                toasts.messages.map { it.text } shouldContainExactly ["Added 1 book"]
            }
        }
    })
