package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.api.error.ReadingOrderError
import io.kotest.matchers.string.shouldStartWith
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.web.features.seriesdetail.CosmereOrders
import com.calypsan.listenup.web.design.ToastTone
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.OrderDeletionUi
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.web.ViewportFrames
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event

/** The Library link of the shell: a way out that is not the editor's own. */
private fun OpenEditor.linkOut(): HTMLElement = findAll(".ro nav.crumb a").first()

/** The reading order's editor: what it says, its name, each row's controls, and deleting. Every change saves as made. */
class ReadingOrderEditorPageTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        // --- what it says ---

        test("it has a title and a path back, and no Save or Cancel") {
            frames.onEditor {
                find(".shell-main h1").textContent shouldBe "Edit reading order"
                find(".ro nav.crumb").textContent shouldBe "LibraryCosmereEdit reading order"
                findAll(".ro button").map { it.textContent?.trim() }.let {
                    it shouldNotContain "Save"
                    it shouldNotContain "Cancel"
                }
            }
        }

        test("the series in the path opens the series the order was made for, once the name is in") {
            frames.onEditor {
                click(findAll(".ro nav.crumb a")[1])
                editor.calls shouldContainExactly ["finish:Ultimate Read Order"]

                val _ = editor.events.trySend(ReadingOrderEditorEvent.Finished)
                settle()
                router.current.toUrl() shouldBe "/series/cosmere"
            }
        }

        test("the path names only what it knows while the order is read") {
            frames.onEditor(FakeOrderEditor(ReadingOrderEditorUiState.Loading)) {
                find(".shell-main h1").textContent shouldBe "Edit reading order"
                findAll(".ro [role=status]").size shouldBe 1
                findAll(".ro-row").shouldBeEmpty()
            }
        }

        test("each row says its place, its title and where the book sits") {
            frames.onEditor {
                findAll(".ro-row .ro-num").map { it.textContent } shouldContainExactly ["1", "2", "3", "4", "5"]
                rowTitles() shouldContainExactly
                    ["Elantris", "The Final Empire", "The Well of Ascension", "The Hero of Ages", "Warbreaker"]
                findAll(".ro-row .ro-s").map { it.textContent } shouldContainExactly
                    [
                        "Elantris",
                        "Mistborn Era 1 · Book 1",
                        "Mistborn Era 1 · Book 2",
                        "Mistborn Era 1 · Book 3",
                        "Also in Cosmere",
                    ]
                find(".ro-books-h").textContent shouldContain "In this order · 5"
                find(".ro-books-h").textContent shouldContain
                    "drag a handle, or focus it and use Space and the arrow keys"
                find(".ro-series").textContent shouldBe "SeriesCosmere"
            }
        }

        test("a numbered book says its series and number, even when that series is the order's own") {
            val numbered = ultimateRows().take(1).map { it.copy(place = BookPlaceUi("Cosmere", true, "3")) }
            frames.onEditor(FakeOrderEditor(ultimateEditor(rows = numbered))) {
                find(".ro-row .ro-s").textContent shouldBe "Cosmere · Book 3"
            }
        }

        test("an order with no books says so") {
            frames.onEditor(FakeOrderEditor(ultimateEditor(rows = []))) {
                findAll(".ro-row").shouldBeEmpty()
                find(".ro").textContent shouldContain "No books in this order yet"
            }
        }

        test("offline it says where the changes are, and everything still works") {
            frames.onEditor(FakeOrderEditor(ultimateEditor(isOnline = false))) {
                find(".ro-offline").textContent shouldBe
                    "You're offlineThis order is saved in this browser. Others see it once you're back online."
                click(named("Remove Elantris"))
                editor.calls shouldContainExactly ["remove:e-el"]
            }
        }

        test("online there is no offline note") {
            frames.onEditor {
                rowTitles().size shouldBe 5
                findAll(".ro-offline").shouldBeEmpty()
            }
        }

        // --- the name ---

        test("typing a name saves nothing, and takes its error away") {
            frames.onEditor {
                editor.update { copy(nameError = ReadingOrderError.InvalidName()) }
                settle()
                find(".ro-name .f-err").textContent shouldBe "Reading order names need 1 to 80 characters."

                type("Cosmere, slowly")

                editor.calls shouldContainExactly ["clearNameError"]
                findAll(".ro-name .f-err").shouldBeEmpty()
            }
        }

        test("Enter saves the name where its error can show, once, however the field is then left") {
            frames.onEditor {
                type("Cosmere, slowly")
                press("Enter")
                nameField().blur()
                settle()

                editor.calls.filter { it.startsWith("name:") || it.startsWith("leave:") } shouldContainExactly ["name:Cosmere, slowly"]
            }
        }

        test("leaving the field saves the name where its error can show") {
            frames.onEditor {
                type("Cosmere, slowly")
                nameField().blur()
                settle()

                editor.calls.filter { it.startsWith("name:") || it.startsWith("leave:") } shouldContainExactly ["name:Cosmere, slowly"]
            }
        }

        test("a name refused on leaving the field is refused under it, once, and not again on the way out") {
            val editor = FakeOrderEditor().apply { refusal = ReadingOrderError.InvalidName() }
            frames.onEditor(editor) {
                type(" ")
                nameField().blur()
                settle()
                find(".ro-name .f-err").textContent shouldBe "Reading order names need 1 to 80 characters."
                timesRefused() shouldBe 1

                pointAndClick(linkOut())
                router.current.toUrl() shouldNotBe EDITOR_PATH
                editor.reported.shouldBeEmpty()
            }
        }

        test("a name refused by the path back to the series is refused once, under the field") {
            val editor = FakeOrderEditor().apply { refusal = ReadingOrderError.InvalidName() }
            frames.onEditor(editor) {
                type(" ")
                pointAndClick(findAll(".ro nav.crumb a")[1])

                router.current.toUrl() shouldBe EDITOR_PATH
                findAll(".ro-name .f-err").size shouldBe 1
                timesRefused() shouldBe 1
            }
        }

        test("a link pressed straight from the field takes the page away, and a refused name is still reported") {
            val editor = FakeOrderEditor().apply { refusal = ReadingOrderError.InvalidName() }
            frames.onEditor(editor) {
                type(" ")
                pointAndClick(linkOut())

                router.current.toUrl() shouldNotBe EDITOR_PATH
                timesRefused() shouldBe 1
                editor.reported.size shouldBe 1
            }
        }

        test("another window taking the focus is not leaving the field: the tab closing there reports it once") {
            val editor = FakeOrderEditor().apply { refusal = ReadingOrderError.InvalidName() }
            frames.onEditor(editor) {
                type(" ")
                // What the browser sends when its window loses focus: the field still holds the page's own.
                val _ = nameField().dispatchEvent(Event("focusout", EventInit(bubbles = true)))
                val _ = kotlinx.browser.window.dispatchEvent(Event("pagehide"))
                settle()

                editor.calls.filter { it.startsWith("name:") || it.startsWith("leave:") } shouldContainExactly ["leave: "]
                timesRefused() shouldBe 1
            }
        }

        test("a name nobody changed is not saved again") {
            frames.onEditor {
                nameField().focus()
                press("Enter")
                nameField().blur()
                settle()
                editor.calls.shouldBeEmpty()

                type("Cosmere, slowly")
                nameField().blur()
                settle()
                editor.calls shouldContainExactly ["clearNameError", "name:Cosmere, slowly"]
            }
        }

        test("leaving the page saves the name being typed, while the session is still open") {
            val editor = FakeOrderEditor()
            frames.onEditor(editor) {
                type("Cosmere, slowly")
                editor.closed shouldBe 0
                router.navigate(com.calypsan.listenup.web.nav.Routes.library)
                settle()

                editor.calls.filter { it.startsWith("name:") || it.startsWith("leave:") } shouldContainExactly ["leave:Cosmere, slowly"]
                editor.closed shouldBe 1
            }
        }

        test("closing the tab saves the name being typed") {
            frames.onEditor {
                type("Cosmere, slowly")
                val _ = kotlinx.browser.window.dispatchEvent(Event("pagehide"))

                editor.calls.filter { it.startsWith("name:") || it.startsWith("leave:") } shouldContainExactly ["leave:Cosmere, slowly"]
            }
        }

        test("the path back to the series waits for the name, and Finished takes it there") {
            frames.onEditor {
                type("Cosmere, slowly")
                click(findAll(".ro nav.crumb a")[1])

                editor.calls.filter { it.startsWith("finish:") } shouldContainExactly ["finish:Cosmere, slowly"]
                router.current.toUrl() shouldBe EDITOR_PATH

                val _ = editor.events.trySend(ReadingOrderEditorEvent.Finished)
                settle()
                router.current.toUrl() shouldBe "/series/cosmere"
            }
        }

        test("an order that has gone is not named on the way out") {
            frames.onEditor {
                type("Cosmere, slowly")
                editor.state.value = ReadingOrderEditorUiState.Gone
                settle()

                router.current.toUrl() shouldBe "/series/cosmere"
                editor.calls.filter { it.startsWith("name:") || it.startsWith("leave:") }.shouldBeEmpty()
            }
        }

        test("a name changed elsewhere replaces the text, but one's own save never eats newer typing") {
            frames.onEditor {
                editor.update { copy(name = "Renamed on the phone") }
                settle()
                nameField().value shouldBe "Renamed on the phone"

                type("Mine")
                press("Enter")
                type("Mine, and more")
                editor.update { copy(name = "Mine") }
                settle()
                nameField().value shouldBe "Mine, and more"
            }
        }

        // --- each row's controls ---

        test("the buttons on a row move it and take it out, by name") {
            frames.onEditor {
                click(named("Move Elantris down"))
                click(named("Move Warbreaker up"))
                rowTitles() shouldContainExactly
                    ["The Final Empire", "Elantris", "The Well of Ascension", "Warbreaker", "The Hero of Ages"]
                click(named("Remove Elantris"))
                editor.titles() shouldNotContain "Elantris"
            }
        }

        test("two quick presses of a row's down button move it two places, whatever the page has drawn") {
            frames.onEditor {
                named("Move Elantris down").click()
                named("Move Elantris down").click()
                settle()

                editor.calls shouldContainExactly ["down:e-el", "down:e-el"]
                rowTitles().indexOf("Elantris") shouldBe 2
            }
        }

        test("the first row cannot go up, nor the last down") {
            frames.onEditor {
                (named("Move Elantris up") as HTMLButtonElement).disabled shouldBe true
                (named("Move Warbreaker down") as HTMLButtonElement).disabled shouldBe true
                (named("Move Elantris down") as HTMLButtonElement).disabled shouldBe false
            }
        }

        test("each row's menu offers every move, and Remove") {
            frames.onEditor {
                val chosen = ["Move up", "Move down", "Move to top", "Move to bottom", "Remove from order"]
                val sent = ["up:e-wa", "down:e-wa", "top:e-wa", "bottom:e-wa", "remove:e-wa"]
                chosen.zip(sent).forEach { [item, call] ->
                    click(named("Options for The Well of Ascension"))
                    findAll("[role=menuitem]").map { it.textContent?.trim() } shouldContainExactly chosen
                    click(findAll("[role=menuitem]").first { it.textContent?.trim() == item })
                    withClue(item) { editor.calls.last() shouldBe call }
                }
            }
        }

        test("a menu move that would change nothing is off") {
            frames.onEditor {
                click(named("Options for Elantris"))
                findAll("[role=menuitem]").map { it.hasAttribute("disabled") } shouldContainExactly
                    [true, false, true, false, false]
            }
        }

        test("a move is said aloud, with where the book landed") {
            frames.onEditor {
                click(named("Move Elantris down"))
                said() shouldBe "Elantris, position 2 of 5"
            }
        }

        test("removing a book brings an Undo that puts it back") {
            frames.onEditor {
                click(named("Remove The Final Empire"))
                toasts.messages.map { it.text } shouldContainExactly ["Removed The Final Empire"]

                toasts.messages
                    .single()
                    .action!!
                    .onAction()
                settle()
                editor.calls shouldContainExactly ["remove:e-fe", "undo:e-fe"]
            }
        }

        test("the Undo goes when the editor does") {
            frames.onEditor {
                click(named("Remove The Final Empire"))
                toasts.messages.map { it.text } shouldContainExactly ["Removed The Final Empire"]
                router.navigate(
                    com.calypsan.listenup.web.nav.Routes
                        .series("cosmere"),
                )
                settle()
                toasts.messages.shouldBeEmpty()
            }
        }

        // --- deleting ---

        test("Delete… asks first, and Cancel leaves the order alone") {
            frames.onEditor {
                click(button("Delete…"))
                find("dialog .dlg-t").textContent shouldBe "Delete Ultimate Read Order?"
                click(button("Cancel"))

                editor.calls shouldContainExactly ["openDelete", "dismissDelete"]
                findAll("dialog").shouldBeEmpty()
                awaitFocus { button("Delete…") }
            }
        }

        test("the dialog says who follows the order, in one sentence each") {
            val theirs = "Their books and listening progress stay as they are."
            val yours = "Your books and listening progress stay as they are."
            val sentences =
                [
                    OrderFollowersUi.Unknown to "Anyone who follows it will stop following it. $theirs",
                    OrderFollowersUi.Nobody to "No one follows it. Books and listening progress stay as they are.",
                    OrderFollowersUi.OnlyYou to "Only you follow it. You'll stop following it. $yours",
                    OrderFollowersUi.OnePerson to "1 person follows it. They'll stop following it. $theirs",
                    OrderFollowersUi.People(3, includesYou = false) to
                        "3 people follow it. They'll stop following it. $theirs",
                    OrderFollowersUi.People(3, includesYou = true) to
                        "3 people follow it, you included. You'll all stop following it. $yours",
                ]
            frames.onEditor {
                sentences.forEach { [followers, sentence] ->
                    editor.update { copy(deletion = OrderDeletionUi(followers, isDeleting = false)) }
                    settle()
                    find("dialog .dlg-p").textContent shouldBe sentence
                }
            }
        }

        test("while it deletes, the dialog stays with both buttons off") {
            frames.onEditor {
                click(button("Delete…"))
                click(button("Delete order"))
                click(button("Deleting…"))
                click(button("Cancel"))

                editor.calls shouldContainExactly ["openDelete", "confirmDelete"]
                findAll("dialog .dlg-actions button").map { it.getAttribute("aria-disabled") } shouldContainExactly
                    ["true", "true"]
            }
        }

        test("Delete… waits, and says so, until it knows who follows the order") {
            val editor = FakeOrderEditor().apply { followersOnOpen = OrderFollowersUi.Counting }
            frames.onEditor(editor) {
                click(button("Delete…"))
                click(button("Delete…"))

                findAll("dialog").shouldBeEmpty()
                button("Delete…").getAttribute("aria-busy") shouldBe "true"
                button("Delete…").getAttribute("aria-disabled") shouldBe "true"
                editor.calls shouldContainExactly ["openDelete"]

                editor.update { copy(deletion = deletion?.copy(followers = OrderFollowersUi.OnePerson)) }
                settle()
                find("dialog .dlg-p").textContent.orEmpty() shouldStartWith "1 person follows it."
                button("Delete…").hasAttribute("aria-busy") shouldBe false
                awaitFocus { button("Cancel") }
            }
        }

        test("a delete that fails closes the dialog, and focus goes back to Delete…") {
            frames.onEditor {
                click(button("Delete…"))
                click(button("Delete order"))
                editor.update { copy(deletion = null) }
                settle()

                findAll("dialog").shouldBeEmpty()
                awaitFocus { button("Delete…") }
            }
        }

        test("an error arriving over the delete dialog leaves it open") {
            frames.onEditor {
                click(button("Delete…"))
                toasts.show("Couldn't reach the server.", ToastTone.Failure)
                settle()

                isReachable(toastsShown().single()) shouldBe true
                findAll("dialog[open]").size shouldBe 1
                editor.calls shouldContainExactly ["openDelete"]
            }
        }

        test("an Undo that could not be saved offers Undo again") {
            frames.onEditor {
                click(named("Remove The Final Empire"))
                click(toastsShown().single().querySelector(".t-act").unsafeCast<HTMLElement>())
                toasts.messages.shouldBeEmpty()

                val _ = editor.events.trySend(ReadingOrderEditorEvent.Removed("The Final Empire", editor.lastRemoval!!))
                settle()

                toasts.messages.map { it.text to it.action?.label } shouldContainExactly
                    ["Removed The Final Empire" to "Undo"]
            }
        }

        test("leaving while it deletes still says it was deleted") {
            frames.onEditor {
                click(button("Delete…"))
                click(button("Delete order"))
                router.navigate(com.calypsan.listenup.web.nav.Routes.library)
                settle()
                val _ = editor.events.trySend(ReadingOrderEditorEvent.Deleted("Ultimate Read Order"))
                settle()

                toasts.messages.map { it.text } shouldContainExactly ["Deleted Ultimate Read Order"]
            }
        }

        test("the same words twice in a row are said twice") {
            frames.onEditor {
                val _ = editor.events.trySend(ReadingOrderEditorEvent.Moved("Elantris", 2, 5))
                settle()
                val first = said()
                val _ = editor.events.trySend(ReadingOrderEditorEvent.Moved("Elantris", 2, 5))
                settle()

                first shouldBe "Elantris, position 2 of 5"
                (said() == first) shouldBe false
                said().trim() shouldBe first
            }
        }

        test("an address naming another series is put right to the series the order was made for") {
            frames.onEditor(
                path = "/series/era1/order/ultimate",
                openSeriesDetail = fixedSeriesDetail(CosmereOrders.eraOne()),
            ) {
                settle()
                router.current.toUrl() shouldBe EDITOR_PATH
            }
        }

        test("an order that is gone closes its editor, and leaves no way back to it") {
            frames.onEditor {
                editor.state.value = ReadingOrderEditorUiState.Gone
                settle()
                router.current.toUrl() shouldBe "/series/cosmere"
                editor.closed shouldBe 1
            }
        }

        test("a deletion is said even when the order is gone before the word of it comes") {
            frames.onEditor {
                click(button("Delete…"))
                click(button("Delete order"))
                editor.state.value = ReadingOrderEditorUiState.Gone
                settle()
                router.current.toUrl() shouldBe "/series/cosmere"
                editor.closed shouldBe 1
                val _ =
                    editor.events.trySend(
                        com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
                            .Deleted("Ultimate Read Order"),
                    )
                settle()

                toasts.messages.map { it.text } shouldContainExactly ["Deleted Ultimate Read Order"]
                router.current.toUrl() shouldBe "/series/cosmere"
            }
        }

        test("the first order opened is the one the address names") {
            frames.onEditor { editor.opened shouldContainExactly ["ultimate"] }
        }

        test("nothing is asked of the order just by opening it") {
            frames.onEditor {
                rowTitles().size shouldBe 5
                editor.calls.shouldBeEmpty()
                focused() shouldNotBe null
            }
        }
    })
