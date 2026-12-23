package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.features.seriesdetail.CosmereOrders.startingAt
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.Pointer
import com.calypsan.listenup.web.SMALL_PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.clippedIn
import com.calypsan.listenup.web.contentOverflow
import com.calypsan.listenup.web.contrast
import com.calypsan.listenup.web.over
import com.calypsan.listenup.web.pastTheEdge
import com.calypsan.listenup.web.rgba
import com.calypsan.listenup.web.zoomTextTo200
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.w3c.dom.EventInit
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLDialogElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.KeyboardEventInit

private const val WIDE = 1280

private const val TALL = 900

private const val AA_TEXT = 4.5

/** The narrow end of the phones still sold. */
private const val NARROW_PHONE = 360

private fun ViewportFrame.finishedShouldSitBesideItsBook() {
    val row = find("ol .sd-book:has(.sd-done)")
    val text = rect(row.querySelector(".sd-book-text")!!)
    val pill = rect(row.querySelector(".sd-done")!!)
    withClue("row ${rect(row).width}, text ${text.left}..${text.right}, Finished ${pill.width} wide") {
        pill.left shouldBeGreaterThanOrEqual text.right
    }
}

/**
 * The order button and the picker it opens, driven the way a reader drives them: in a wide window, where the picker
 * hangs from the button, and on a phone, where it is a bottom sheet.
 */
class SeriesOrderPickerTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        val chosen = mutableListOf<SeriesOrderChoiceUi>()
        beforeTest { chosen.clear() }

        fun page(
            state: SeriesDetailUiState.Ready,
            width: Int = WIDE,
            pointer: Pointer = Pointer.Mouse,
        ): ViewportFrame =
            frames.mount(width, TALL, pointer) {
                InShell { testSeriesDetailPage(state = state, onChooseOrder = { chosen += it }) }
            }

        fun ViewportFrame.button() = find(".sd-ord-btn")

        fun ViewportFrame.options() = findAll("[role=option]")

        fun ViewportFrame.focused() = host.ownerDocument!!.activeElement

        suspend fun ViewportFrame.openPicker() {
            button().focus()
            button().click()
            awaitFrame()
            awaitFrame()
        }

        fun ViewportFrame.press(key: String) {
            (focused() as HTMLElement)
                .dispatchEvent(KeyboardEvent("keydown", KeyboardEventInit(key = key, bubbles = true, cancelable = true)))
        }

        suspend fun ViewportFrame.awaitClosed() =
            withTimeout(2_000) { while (findAll(".sd-orders").isNotEmpty() || focused() != button()) delay(10) }

        // --- the button ---

        test("the button says the order in force, and that it opens a dialog") {
            val frame = page(CosmereOrders.offered())

            frame.button().textContent shouldBe "Order: Series order"
            frame.button().getAttribute("aria-haspopup") shouldBe "dialog"
            frame.button().getAttribute("aria-expanded") shouldBe "false"
        }

        test("an order from above is named with the series it was made for") {
            page(CosmereOrders.eraOne()).find(".sd-ord-from").textContent shouldBe "From Cosmere"
            page(CosmereOrders.ultimate()).findAll(".sd-ord-from").shouldBeEmpty()
        }

        // --- what is on offer ---

        test("the built-in two lead, then the page's own orders") {
            val frame = page(CosmereOrders.offered())
            frame.openPicker()

            frame.findAll("[role=listbox] [role=group]").map { it.getAttribute("aria-label") } shouldContainExactly
                ["Built in", "Made for Cosmere"]
            frame.options().map { it.getAttribute("aria-label") } shouldContainExactly
                [
                    "Series order, Each sub-series in turn, then Cosmere's own books",
                    "Publication order, By first release date",
                    "In-world chronology, By Jess · 18 books",
                    "Ultimate Read Order, By Simon · 12 books",
                ]
        }

        test("orders from a series above say so, how many of their books are here, and whose choice is followed") {
            val frame = page(CosmereOrders.eraOne())
            frame.openPicker()

            frame.findAll("[role=listbox] [role=group]").map { it.getAttribute("aria-label") } shouldContainExactly
                ["Built in", "From Cosmere"]
            frame.options().map { it.getAttribute("aria-label") } shouldContainExactly
                [
                    "Series order, By book number",
                    "Publication order, By first release date",
                    "Ultimate Read Order, By Simon · 2 of 12 books are here · Following on Cosmere",
                ]
            frame.find(".sd-ord-note").textContent shouldBe
                "Choosing an order here changes Mistborn Era 1, not the series above it."
        }

        test("a built-in order says it is followed only when a series above chose it") {
            val publication = CosmereOrders.publication()
            val own = page(publication)
            own.openPicker()
            own.options()[1].getAttribute("aria-label") shouldBe "Publication order, By first release date"

            val inherited = page(publication.copy(order = publication.order.copy(inheritedFrom = CosmereOrders.cosmere)))
            inherited.openPicker()
            inherited.options()[1].getAttribute("aria-label") shouldBe
                "Publication order, By first release date · Following on Cosmere"
        }

        test("a page with no made orders still offers the built-in two, and no note about a series above") {
            val frame = page(groupedCosmere().copy(order = SeriesOrderUi()))
            frame.openPicker()

            frame.options().size shouldBe 2
            frame.findAll(".sd-ord-note").shouldBeEmpty()
        }

        test("only the order in force is selected, with a tick as well as a tint") {
            val frame = page(CosmereOrders.ultimate())
            frame.openPicker()

            frame.options().map { it.getAttribute("aria-selected") } shouldContainExactly ["false", "false", "false", "true"]
            frame.options().map { it.querySelector("svg") != null } shouldContainExactly [false, false, false, true]
        }

        // --- choosing, and the keyboard ---

        [WIDE, PHONE].forEach { width ->
            test("at ${width}px picking an order follows it, closes the picker and gives focus back to the button") {
                val frame = page(CosmereOrders.offered(), width)
                frame.openPicker()
                frame.button().getAttribute("aria-expanded") shouldBe "true"

                frame.options()[3].click()

                frame.awaitClosed()
                chosen shouldBe [CosmereOrders.ultimateChoice]
                frame.button().getAttribute("aria-expanded") shouldBe "false"
            }

            test("at ${width}px the picker opens on the order in force, its one tab stop") {
                val frame = page(CosmereOrders.ultimate(), width)
                frame.openPicker()

                frame.focused() shouldBe frame.options()[3]
                frame.options().map { it.getAttribute("tabindex") } shouldContainExactly ["-1", "-1", "-1", "0"]
            }
        }

        test("each option picks its own order") {
            val frame = page(CosmereOrders.offered())
            [0, 1, 2].forEach { index ->
                frame.openPicker()
                frame.options()[index].click()
                frame.awaitClosed()
            }

            chosen shouldBe [SeriesOrderChoiceUi.Series, SeriesOrderChoiceUi.Publication, SeriesOrderChoiceUi.UserMade("in-world")]
        }

        test("the arrows, Home and End walk every order across groups without picking one") {
            val frame = page(CosmereOrders.offered())
            frame.openPicker()
            frame.focused() shouldBe frame.options()[0]

            frame.press("ArrowDown")
            frame.press("ArrowDown")
            frame.focused() shouldBe frame.options()[2]
            frame.press("End")
            frame.focused() shouldBe frame.options()[3]
            frame.press("ArrowDown")
            frame.focused() shouldBe frame.options()[0]
            frame.press("ArrowUp")
            frame.focused() shouldBe frame.options()[3]
            frame.press("Home")
            frame.focused() shouldBe frame.options()[0]

            chosen.shouldBeEmpty()
        }

        test("an order is a real button, so Enter and Space pick it") {
            val frame = page(CosmereOrders.offered())
            frame.openPicker()

            frame.options().all { it is HTMLButtonElement && !it.disabled } shouldBe true
        }

        test("Escape closes the hanging picker, picks nothing, and gives focus back") {
            val frame = page(CosmereOrders.offered())
            frame.openPicker()

            frame.press("Escape")

            frame.awaitClosed()
            chosen.shouldBeEmpty()
        }

        test("on a phone the picker is a modal sheet, and dismissing it gives focus back") {
            val frame = page(CosmereOrders.offered(), PHONE)
            frame.openPicker()

            val sheet = frame.find("dialog.sd-orders") as HTMLDialogElement
            sheet.matches(":modal") shouldBe true
            frame.find("#sd-orders-title").textContent shouldBe "Reading orders"
            frame.rect(sheet).bottom shouldBe TALL.toDouble()

            sheet.dispatchEvent(Event("cancel", EventInit(cancelable = true)))

            frame.awaitClosed()
            chosen.shouldBeEmpty()
        }

        // --- search ---

        test("eight orders need no search; nine get one that counts everything on offer") {
            val many = CosmereOrders.manyOrders()
            val group = many.order.groups.single()
            val eight = page(many.copy(order = many.order.copy(groups = [group.copy(options = group.options.take(8))])))
            eight.openPicker()
            eight.findAll(".sd-orders input").shouldBeEmpty()

            val nine = page(many)
            nine.openPicker()
            nine.find(".sd-orders input").getAttribute("aria-label") shouldBe "Search 11 orders"
        }

        test("searching narrows the list, the arrow steps into it, and finding nothing is announced") {
            val frame = page(CosmereOrders.manyOrders())
            frame.openPicker()
            val status = frame.find(".sd-orders [role=status]")
            status.textContent shouldBe ""
            val field = frame.find(".sd-orders input") as HTMLInputElement

            suspend fun type(text: String) {
                field.focus()
                field.value = text
                field.dispatchEvent(Event("input", EventInit(bubbles = true)))
                awaitFrame()
            }

            type("PATH 3")
            frame.options().map { it.getAttribute("aria-label") } shouldContainExactly ["Reading path 3, By Simon · 5 books"]
            frame.press("ArrowDown")
            frame.focused() shouldBe frame.options().single()

            type("nothing like it")
            frame.findAll("[role=listbox]").shouldBeEmpty()
            frame.find(".sd-orders [role=status]") shouldBe status
            status.textContent shouldBe "No orders match that search."
        }

        // --- how it fits ---

        test("the hanging picker stays on screen") {
            val frame = page(CosmereOrders.manyOrders())
            frame.openPicker()

            val panel = frame.rect(frame.find(".sd-orders"))
            panel.left shouldBeGreaterThanOrEqual 0.0
            panel.right shouldBeLessThanOrEqual WIDE.toDouble()
            panel.bottom shouldBeLessThanOrEqual TALL.toDouble()
        }

        [
            "a long name" to CosmereOrders.manyOrders(),
            "an order from above" to CosmereOrders.eraOne(),
            "publication" to CosmereOrders.publication(),
        ].forEach { [what, state] ->
            [SMALL_PHONE, PHONE, 768, WIDE].forEach { width ->
                test("at ${width}px $what fits, at 100% text and at 200%") {
                    val frame = page(state, width)
                    frame.awaitFonts()
                    withClue("100%: ${frame.pastTheEdge()}") { frame.contentOverflow() shouldBe 0 }

                    frame.zoomTextTo200()
                    awaitFrame()
                    withClue("200%: ${frame.pastTheEdge()}") { frame.contentOverflow() shouldBe 0 }
                }
            }
        }

        test("on a phone at 200% text the button and the sheet cut no words off") {
            val frame = page(CosmereOrders.manyOrders(), SMALL_PHONE)
            frame.zoomTextTo200()
            frame.openPicker()

            frame.clippedIn(".sd-ord-btn").shouldBeEmpty()
            frame.clippedIn(".sd-ord-opt").shouldBeEmpty()
            val sheet = frame.find(".sd-orders")
            sheet.scrollWidth shouldBe sheet.clientWidth
        }

        test("the button, the options, the fold and the full-order link are 44px targets") {
            val frame = page(CosmereOrders.eraOne(), PHONE, Pointer.Touch)
            frame.openPicker()

            [".sd-ord-btn", ".sd-ord-opt", ".sd-outside .sd-group-link", ".sd-ord-full"].forEach { selector ->
                withClue(selector) { frame.rect(frame.find(selector)).height shouldBeGreaterThanOrEqual 44.0 }
            }
        }

        ["light", "dark"].forEach { theme ->
            test("$theme: words on the selected order and the next book read at 4.5:1") {
                val frame = page(CosmereOrders.ultimate())
                frame.host.ownerDocument!!
                    .documentElement!!
                    .setAttribute("data-theme", theme)
                frame.openPicker()

                [
                    "[aria-selected=true]" to ".sd-ord-detail",
                    ".sd-book.is-next" to ".sd-book-sub",
                    ".sd-book.is-next" to ".sd-num",
                ].forEach { [tinted, words] ->
                    val surface = rgba(frame.css(frame.find("section"), "background-color"))
                    val ground = over(rgba(frame.css(frame.find(tinted), "background-color")), surface)
                    val ink = rgba(frame.css(frame.find("$tinted $words"), "color"))
                    withClue("$tinted $words") { contrast(over(ink, ground), ground) shouldBeGreaterThanOrEqual AA_TEXT }
                }
            }
        }

        test("on a phone the order button names its order without breaking a word, at 200% text too") {
            val frame = page(CosmereOrders.eraOne(), PHONE)
            frame.zoomTextTo200()
            frame.awaitFonts()

            val words = frame.rect(frame.find(".sd-ord-words"))
            val from = frame.rect(frame.find(".sd-ord-from"))
            from.top shouldBeGreaterThanOrEqual words.bottom
        }

        [PHONE, NARROW_PHONE].forEach { width ->
            [1, 28, 128].forEach { place ->
                test("at ${width}px Finished stays beside the book at place $place, at normal text size") {
                    val frame = page(CosmereOrders.ultimate().startingAt(place), width)
                    frame.awaitFonts()

                    frame.finishedShouldSitBesideItsBook()
                }

                test("at ${width}px Finished stays beside the book at place $place before the web fonts arrive") {
                    val frame = page(CosmereOrders.ultimate().startingAt(place), width)
                    frame.withoutWebFonts()
                    awaitFrame()

                    frame.finishedShouldSitBesideItsBook()
                }
            }
        }

        test("at ${NARROW_PHONE}px Finished stays beside the book at place 128 in a wide fallback font") {
            val frame = page(CosmereOrders.ultimate().startingAt(128), NARROW_PHONE)
            frame.withWideFont()

            frame.finishedShouldSitBesideItsBook()
        }

        [PHONE, NARROW_PHONE].forEach { width ->
            test("at ${width}px and 200% text Finished drops under the title instead of squeezing it") {
                val frame = page(CosmereOrders.ultimate().startingAt(128), width)
                frame.zoomTextTo200()
                frame.awaitFonts()

                val row = frame.find("ol .sd-book:has(.sd-done)")
                val text = frame.rect(row.querySelector(".sd-book-text")!!)
                frame.rect(row.querySelector(".sd-done")!!).top shouldBeGreaterThanOrEqual text.bottom
            }
        }

        test("the panel heading still reads Books, with its count") {
            page(CosmereOrders.offered()).find(".pn-tools").textContent.orEmpty() shouldContain "Books5"
        }
    })
