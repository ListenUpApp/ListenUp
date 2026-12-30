package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartOverlapUi
import com.calypsan.listenup.client.presentation.readingorder.PartsAdded
import com.calypsan.listenup.client.presentation.readingorder.PartsAddedToken
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.ViewportFrames
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.w3c.dom.Element
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event

private fun OpenEditor.chapter(index: Int): HTMLElement = find(".pc-ch[data-chapter='$index']")

private fun OpenEditor.end(label: String): HTMLElement = findAll(".pc-end").first { it.textContent.orEmpty().startsWith(label) }

private fun OpenEditor.chosen(): List<String> = findAll(".pc-ch[aria-selected=true] .pc-ch-t").map { it.textContent.orEmpty() }

private fun OpenEditor.stop(): Element? = findAll(".pc-ch[tabindex='0']").single()

private suspend fun OpenEditor.enter(
    field: HTMLElement,
    text: String,
) {
    field.focus()
    field.unsafeCast<HTMLInputElement>().value = text
    val _ = field.dispatchEvent(Event("input", EventInit(bubbles = true)))
    settle()
}

internal suspend fun OpenEditor.menuItem(
    title: String,
    item: String,
) {
    click(named("Options for $title"))
    click(findAll("[role=menuitem]").first { it.textContent == item })
}

/** Choosing a run of chapters of a book, from an entry's menu and from the books to add. */
class PartChooserTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        suspend fun choosing(
            editor: FakeOrderEditor = storyEditor(),
            width: Int = WIDE,
            check: suspend OpenEditor.() -> Unit,
        ) = frames.onEditor(editor, width = width) {
            menuItem("Lanterns at Low Tide", "Add part of this book…")
            check()
        }

        // --- the ways in ---

        test("a book with chapters offers a part of itself, a part offers to be changed, and neither offers both") {
            frames.onEditor(storyEditor()) {
                val offered =
                    ["The Harbour Wall", "The Ferryman’s Bell", "Breakwater"].map { title ->
                        click(named("Options for $title"))
                        val items = findAll("[role=menuitem]").map { it.textContent.orEmpty() }
                        press("Escape")
                        items.filter { "part" in it }
                    }
                offered shouldContainExactly [["Add part of this book…"], ["Edit part…"], []]

                menuItem("The Ferryman’s Bell", "Edit part…")
                editor.calls shouldContain "chooser:OpenForRow(entryId=e-bell)"
            }
        }

        test("a book chosen to be added can be added whole or in parts") {
            frames.onEditor(storyEditor()) {
                find(".ro-much").getAttribute("aria-label") shouldBe "How much of it"
                findAll(".ro-much [role=radio]").map { it.textContent } shouldContainExactly
                    ["Whole book", "Choose parts…"]
                find(".ro-much [aria-checked=true]").textContent shouldBe "Whole book"

                click(button("Choose parts…"))

                editor.calls shouldContain "chooser:OpenForBook(bookId=lc2)"
                findAll("dialog.pc-dlg[open]").size shouldBe 1
            }
        }

        test("the chosen parts are named, can be changed, and give way to the whole book") {
            val names = ["The Ferryman’s Bell", "Salt and Thunder"]
            frames.onEditor(storyEditor(books = LanternCoast.books(partNames = names))) {
                val parts = find(".ro-much [aria-checked=true]")
                parts.textContent shouldBe "2 partsThe Ferryman’s Bell, Salt and ThunderChange"
                find(".ro-add-go").textContent shouldBe "Add 2 parts"

                click(findAll(".ro-much [role=radio]").first())
                editor.calls shouldContain "wholeBook:lc2"
            }
        }

        test("the arrows only move between the two amounts") {
            frames.onEditor(storyEditor()) {
                val [whole, parts] = findAll(".ro-much [role=radio]")
                whole.getAttribute("tabindex") shouldBe "0"
                parts.getAttribute("tabindex") shouldBe "-1"
                whole.focus()

                press("ArrowDown").shouldBeTrue()

                focused() shouldBe parts
                editor.calls.filter { it.startsWith("chooser") }.shouldBeEmpty()
            }
        }

        test("a book that isn't chosen, or has one chapter, has no parts to choose") {
            for (books in [LanternCoast.books(isChosen = false), LanternCoast.books(hasParts = false)]) {
                frames.onEditor(storyEditor(books = books)) { findAll(".ro-much").shouldBeEmpty() }
            }
        }

        test("books and parts together are counted as what they are") {
            val mixed = LanternCoast.books(partNames = ["The Ferryman’s Bell"]).copy(selectedCount = 3)
            frames.onEditor(storyEditor(books = mixed)) {
                find(".ro-add-go").textContent shouldBe "Add 3 to the order"
            }
        }

        // --- choosing ---

        test("it opens on the book's chapters, with focus in the list") {
            choosing {
                find("dialog.pc-dlg h2").textContent shouldBe "Choose chapters from Lanterns at Low Tide"
                awaitFocus { chapter(0) }
                find(".pc-list").getAttribute("role") shouldBe "listbox"
                findAll(".pc-ch").size shouldBe 8
                find(".pc-total").textContent shouldBe "Tap the chapter it starts with"
                findAll(".pc-end-v").map { it.textContent } shouldContainExactly ["Choose one", "Not chosen"]
            }
        }

        test("one chapter is enough to add") {
            choosing {
                button("Add part").getAttribute("aria-disabled") shouldBe "true"

                click(chapter(4))

                chosen() shouldContainExactly ["Salt and Thunder"]
                find(".pc-name input").unsafeCast<HTMLInputElement>().value shouldBe "Salt and Thunder"
                click(button("Add part"))
                editor.calls.last() shouldBe "chooser:Done"
            }
        }

        test("the second choice ends the run, whose ends say First and Last") {
            choosing {
                click(chapter(1))
                find(".pc-total").textContent shouldBe "Tap the chapter it ends with"
                end("Last chapter").getAttribute("aria-pressed") shouldBe "true"

                click(chapter(3))

                chosen() shouldContainExactly ["The Ferryman’s Bell", "The Crossing", "The Far Bank"]
                findAll(".pc-ch-end").map { it.textContent } shouldContainExactly ["First", "Last"]
                findAll(".pc-end").map { it.textContent } shouldContainExactly
                    ["First chapter1 · The Ferryman’s Bell", "Last chapter3 · The Far Bank"]
                find(".pc-total").textContent shouldBe "3 chapters · 1h 41m"
            }
        }

        test("the list is one Tab stop: arrows move, Home and End jump, Enter is the button's own") {
            choosing {
                awaitFocus { chapter(0) }
                press("ArrowDown")
                focused() shouldBe chapter(1)
                stop() shouldBe chapter(1)
                press("End")
                focused() shouldBe chapter(7)
                press("Home")
                focused() shouldBe chapter(0)
                editor.calls.none { "PickChapter" in it }.shouldBeTrue()
            }
        }

        test("choosing keeps focus on the chapter") {
            choosing {
                click(chapter(2))
                awaitFocus { chapter(2) }
                stop() shouldBe chapter(2)
            }
        }

        test("a search narrows the list, and a choice from it shows the whole book again at that chapter") {
            val long = LanternCoast.choosing(chapters = LanternCoast.manyChapters(120))
            choosing(storyEditor(long)) {
                val search = named("Search chapters")
                enter(search, "Chapter 77")
                findAll(".pc-ch").size shouldBe 1

                press("ArrowDown")
                focused() shouldBe chapter(76)
                click(chapter(76))

                findAll(".pc-ch").size shouldBe 120
                awaitFocus { chapter(76) }
                val list = frame.rect(find(".pc-list"))
                val row = frame.rect(chapter(76))
                (row.top >= list.top && row.bottom <= list.bottom).shouldBeTrue()
                search.unsafeCast<HTMLInputElement>().value shouldBe ""
            }
        }

        test("a search that finds nothing says so") {
            choosing {
                enter(named("Search chapters"), "lighthouse")
                findAll(".pc-ch").shouldBeEmpty()
                find(".pc-pane [role=status]").textContent shouldBe "No chapters match that search."
            }
        }

        test("choosing an end again goes to its chapter, out of a search too") {
            val long = LanternCoast.choosing(chapters = LanternCoast.manyChapters(120))
            choosing(storyEditor(long)) {
                click(chapter(3))
                click(chapter(90))
                enter(named("Search chapters"), "Chapter 77")

                click(end("First chapter"))

                awaitFocus { chapter(3) }
                end("First chapter").getAttribute("aria-pressed") shouldBe "true"
                click(chapter(5))
                chosen().size shouldBe 86
            }
        }

        test("a part already in the order with some of these chapters is mentioned, and is no reason to stop") {
            val overlaps = { run: IntRange ->
                if (1 in run) [PartOverlapUi("Bells", ShownChapters(1, 1))] else emptyList()
            }
            choosing(storyEditor(overlaps = overlaps)) {
                click(chapter(1))
                find(".pc-notes").textContent shouldBe "Chapter 1 is also in Bells. That’s fine."
                button("Add part").hasAttribute("aria-disabled").shouldBeFalse()
            }
        }

        test("the notes are read out as they come: their live region is there before them, and takes no room") {
            choosing {
                val notes = find(".pc-notes")
                notes.textContent shouldBe ""
                frame.css(notes, "display") shouldBe "block"
                frame.css(notes, "position") shouldBe "absolute"
                frame.rect(notes).height shouldBe 1.0
            }
        }

        test("overlaps are worded by how many there are") {
            overlapLine([PartOverlapUi("Bells", ShownChapters(1, 3))]) shouldBe
                "Chapters 1 to 3 are also in Bells. That’s fine."
            overlapLine([PartOverlapUi("Bells", null)]) shouldBe
                "Some of these chapters are also in Bells. That’s fine."
            overlapLine([PartOverlapUi("Bells", ShownChapters(1, 1)), PartOverlapUi("Salt", ShownChapters(2, 2))]) shouldBe
                "Some of these chapters are also in Bells, Salt. That’s fine."
            overlapLine([]) shouldBe null
        }

        test("the name is the reader's to change, and Enter in it adds") {
            choosing {
                click(chapter(1))
                enter(find(".pc-name input"), "The Bell")
                editor.calls.last() shouldBe "chooser:Rename(name=The Bell)"

                val form = find(".pc-name form")
                val _ = form.dispatchEvent(Event("submit", EventInit(bubbles = true, cancelable = true)))
                settle()
                editor.calls.last() shouldBe "chooser:Done"
            }
        }

        test("a name too long stays as typed, says so and can't be added until it is shortened") {
            choosing {
                click(chapter(1))
                val typed = "a".repeat(201)
                enter(find(".pc-name input"), typed)

                val field = find(".pc-name input") as HTMLInputElement
                field.value shouldBe typed
                field.getAttribute("aria-invalid") shouldBe "true"
                find(".pc-name .f-err").textContent shouldBe "Use 200 characters or fewer."
                button("Add part").getAttribute("aria-disabled") shouldBe "true"

                enter(find(".pc-name input"), "The Bell")
                findAll(".pc-name .f-err").shouldBeEmpty()
                button("Add part").hasAttribute("aria-disabled").shouldBeFalse()
            }
        }

        test("the verb says what becomes of the part") {
            val verbs =
                [PartChooserPurpose.Add, PartChooserPurpose.Use, PartChooserPurpose.Change].map { purpose ->
                    var verb = ""
                    choosing(storyEditor(LanternCoast.choosing(purpose))) {
                        verb = find(".pc-acts .btn-primary").textContent.orEmpty()
                    }
                    verb
                }
            verbs shouldContainExactly ["Add part", "Use part", "Save"]
        }

        test("a part whose chapters are gone asks for them again") {
            val lost = LanternCoast.choosing(PartChooserPurpose.Change).copy(hasLostChapters = true)
            choosing(storyEditor(lost)) { find(".pc-notes").textContent shouldBe "Chapters changed." }
        }

        test("while it saves, the verb keeps its focus and takes no second press") {
            choosing {
                click(chapter(1))
                val add = button("Add part")
                click(add)
                val state = editor.partChooser.value as PartChooserUiState.Chapters
                editor.partChooser.value = state.copy(isSaving = true, canFinish = false)
                settle()

                click(add)

                focused() shouldBe add
                add.getAttribute("aria-busy") shouldBe "true"
                editor.calls.count { it == "chooser:Done" } shouldBe 1
            }
        }

        // --- closing ---

        test("Escape, Close and Cancel forget the choice and hand focus back to the row's menu") {
            val ways: List<suspend OpenEditor.() -> Unit> =
                [
                    { val _ = find("dialog.pc-dlg").dispatchEvent(Event("cancel", EventInit(cancelable = true))) },
                    { click(find("dialog.pc-dlg [aria-label=Close]")) },
                    { click(button("Cancel")) },
                ]
            ways.forEach { close ->
                choosing {
                    close()
                    settle()
                    editor.calls.last() shouldBe "chooser:Close"
                    findAll("dialog.pc-dlg").shouldBeEmpty()
                    awaitFocus { named("Options for Lanterns at Low Tide") }
                }
            }
        }

        test("closing it from the books to add leaves focus on what opened it") {
            frames.onEditor(storyEditor()) {
                click(button("Choose parts…"))
                click(button("Cancel"))
                awaitFocus { button("Choose parts…") }
            }
        }

        // --- a book of stories ---

        test("a book of several stories first offers its chapters by name, and they lead back") {
            choosing(storyEditor(LanternCoast.choosingStories())) {
                find("dialog.pc-dlg h2").textContent shouldBe "Parts of Lanterns at Low Tide"
                val yourself = findAll(".pc-stories .ro-book").first()
                yourself.textContent shouldBe "Choose chapters yourselfAny first and last chapter"
                awaitFocus { yourself }

                click(yourself)
                awaitFocus { chapter(0) }
                click(named("Back"))

                find("dialog.pc-dlg h2").textContent shouldBe "Parts of Lanterns at Low Tide"
                awaitFocus { findAll(".pc-stories .ro-book").first() }
            }
        }

        test("the stories of a book are ticked and added together") {
            val asked = mutableListOf<PartChooserEvent>()
            choosing(storyEditor(LanternCoast.choosingStories(), onEvent = { asked += it })) {
                val stories = { findAll(".pc-stories [role=checkbox]") }
                find(".pc-stories h3").textContent shouldBe "2 stories in this book"
                stories().map { it.textContent } shouldContainExactly
                    ["The Ferryman’s BellCh\u00A01–3 · 1h 41m", "Salt and ThunderCh\u00A04–6 · 2h 46m"]
                button("Add").getAttribute("aria-disabled") shouldBe "true"

                click(stories()[0])
                stories().map { it.getAttribute("aria-checked") } shouldContainExactly ["true", "false"]
                click(button("Select all"))
                stories().map { it.getAttribute("aria-checked") } shouldContainExactly ["true", "true"]
                button("Select none")
                click(button("Add 2 parts"))

                asked.last() shouldBe PartChooserEvent.Done
            }
        }

        test("the whole book can leave the order as its stories come in, where it is in it") {
            choosing(storyEditor(LanternCoast.choosingStories(isChosen = true))) {
                val leaves = { findAll(".pc-foot [role=checkbox]").single() }
                leaves().textContent shouldBe "Take the whole book out of the order"
                leaves().getAttribute("aria-checked") shouldBe "false"
                click(leaves())
                leaves().getAttribute("aria-checked") shouldBe "true"
            }
        }

        test("stories of a book that isn't in the order are used, and nothing leaves it") {
            val using = LanternCoast.choosingStories(PartChooserPurpose.Use, isChosen = true, bookLeaves = null)
            choosing(storyEditor(using)) {
                findAll(".pc-foot [role=checkbox]").shouldBeEmpty()
                button("Use 2 parts").getAttribute("aria-disabled") shouldBe null
            }
        }

        // --- what a screen reader hears ---

        test("a chapter says its name, its place, its length, which end it is and what choosing it does") {
            choosing {
                chapter(6).getAttribute("aria-label") shouldBe "Low Water. Chapter 6 of 6, 46 minutes."
                chapter(0).getAttribute("aria-label") shouldBe "Foreword. 3 minutes."
                chapter(6).getAttribute("aria-description") shouldBe "make it the first chapter"

                click(chapter(1))

                chapter(1).getAttribute("aria-label") shouldBe
                    "The Ferryman’s Bell. Chapter 1 of 6, 32 minutes. First chapter."
                chapter(6).getAttribute("aria-description") shouldBe "make it the last chapter"
            }
        }

        test("each choice is said as a whole, and opening the chooser says nothing of its own") {
            choosing {
                val said = { find(".pc-cols > [role=status]").textContent.orEmpty() }
                said() shouldBe ""
                click(chapter(1))
                said() shouldBe "The Ferryman’s Bell. 1 chapter, 32 minutes."
                click(chapter(3))
                said() shouldBe "The Ferryman’s Bell to The Far Bank. 3 chapters, 1 hour 41 minutes."
            }
        }

        // --- what was added ---

        test("added parts bring an Undo that takes them out") {
            frames.onEditor(storyEditor()) {
                val _ = editor.partsAdded.trySend(PartsAdded(["Salt and Thunder"], 0, PartsAddedToken()))
                settle()
                toasts.messages.single().text shouldBe "Added Salt and Thunder"
                button("Undo").getAttribute("aria-label") shouldBe "Undo: added Salt and Thunder"

                click(button("Undo"))
                editor.calls shouldContain "undoParts"
                toasts.messages.shouldBeEmpty()
            }
        }

        test("Undo says what was added, whatever it was") {
            spokenUndo(PartsAdded(["Bells", "Salt"], 0, PartsAddedToken())) shouldBe "Undo: added 2 parts"
            spokenUndo(PartsAdded(["Bells", "Salt"], 1, PartsAddedToken())) shouldBe "Undo: added 3 to the order"
        }

        test("a newer addition takes the place of the older one's Undo") {
            frames.onEditor(storyEditor()) {
                val _ = editor.partsAdded.trySend(PartsAdded(["Bells", "Salt"], 0, PartsAddedToken()))
                val _ = editor.partsAdded.trySend(PartsAdded(["Bells", "Salt"], 1, PartsAddedToken()))
                settle()
                toasts.messages.map { it.text } shouldContainExactly ["Added 3 to the order"]
            }
        }

        test("on a phone it has the whole window, and Cancel is its Close") {
            choosing(width = PHONE) {
                val box = frame.rect(find("dialog.pc-dlg"))
                box.left shouldBe 0.0
                box.width shouldBe PHONE.toDouble()
                box.height shouldBe 900.0
                frame.isShown(button("Cancel")).shouldBeFalse()
                find("dialog.pc-dlg [aria-label=Close]").let(frame::isShown).shouldBeTrue()
                findAll("dialog.pc-dlg button").map { it.textContent } shouldContain "Add part"
                findAll("dialog.pc-dlg button").map { it.textContent } shouldNotContain "Add book"
                find(".pc-side").textContent.orEmpty() shouldContain "First chapter"
            }
        }
    })
