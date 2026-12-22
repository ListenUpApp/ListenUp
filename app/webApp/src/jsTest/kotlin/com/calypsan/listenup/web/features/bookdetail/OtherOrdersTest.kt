package com.calypsan.listenup.web.features.bookdetail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.RecordingSeriesDetail
import com.calypsan.listenup.web.SMALL_PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.awaitPresent
import com.calypsan.listenup.web.mountAt
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlinx.browser.window
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.EventInit
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.MouseEvent
import org.w3c.dom.events.MouseEventInit
import org.w3c.dom.events.KeyboardEventInit
import org.w3c.dom.pointerevents.PointerEvent
import org.w3c.dom.pointerevents.PointerEventInit

private const val WIDE = 1280

private const val TARGET = 44.0

private const val LONG = "The complete Cosmere, publication-faithful, with every novella and short story in its place"

private val inWorld = otherOrder("in-world")

private val ultimate =
    otherOrder(
        "ultimate",
        orderName = "Ultimate Read Order",
        makerName = null,
        number = 3,
        total = 12,
        followingOn = "The Stormlight Archive",
    )

private val novellas =
    otherOrder(
        "novellas",
        orderName = "Mistborn with novellas",
        number = 5,
        total = 10,
        seriesId = "mistborn",
        seriesName = "Mistborn",
    )

/** The list behind "Also in 3 reading orders": a popover under the line on a wide window, a bottom sheet on a phone. */
class OtherOrdersTest :
    FunSpec({
        val frames = ViewportFrames()
        afterTest { frames.disposeAll() }

        val opened = mutableListOf<BookOrderRow>()
        beforeTest { opened.clear() }

        suspend fun page(
            width: Int = WIDE,
            orders: List<BookOrderRow> = [inWorld, ultimate, novellas],
        ): ViewportFrame =
            frames
                .mount(width) {
                    InShell {
                        testBookDetailPage(
                            state = readyBook(orderLines = [orderLine("mine")], otherOrders = orders),
                            onLookAtOrder = { opened += it },
                        )
                    }
                }.also { awaitPresent(it.host, ".bd-order-more") }

        fun ViewportFrame.line() = find(".bd-order-more")

        fun ViewportFrame.rows() = findAll(".bd-ord-row")

        fun ViewportFrame.focused() = host.ownerDocument!!.activeElement

        suspend fun ViewportFrame.open() {
            line().focus()
            line().click()
            repeat(2) { awaitFrame() }
        }

        suspend fun ViewportFrame.awaitClosed() = withTimeout(2_000) { while (findAll(".bd-ord-panel").isNotEmpty()) delay(10) }

        /** Focus comes back a moment after the list goes. */
        suspend fun ViewportFrame.awaitLineFocused() = withTimeout(2_000) { while (focused() != line()) delay(10) }

        test("the line is a button that says it opens a dialog, and whether it has") {
            val frame = page()

            frame.line().tagName shouldBe "BUTTON"
            frame.line().textContent shouldBe "Also in 3 reading orders"
            frame.line().getAttribute("aria-haspopup") shouldBe "dialog"
            frame.line().getAttribute("aria-expanded") shouldBe "false"
            frame.open()
            frame.line().getAttribute("aria-expanded") shouldBe "true"
        }

        test("the orders are grouped by the series each was made for, in the order they come") {
            val frame = page()
            frame.open()

            frame.find(".bd-ord-panel .dlg-t").textContent shouldBe "Reading orders"
            frame.findAll(".bd-ord-panel [role=group]").map { it.getAttribute("aria-label") } shouldContainExactly
                ["Made for Cosmere", "Made for Mistborn"]
            frame.findAll(".bd-ord-panel [role=group]").map { it.querySelectorAll(".bd-ord-row").length } shouldContainExactly
                [2, 1]
        }

        test("a row is a link that says the book's place, who made it and where else it is followed") {
            val frame = page()
            frame.open()

            frame.rows().map { it.getAttribute("aria-label") } shouldContainExactly
                [
                    "In-world chronology, Book 9 of 18, by Jess",
                    "Ultimate Read Order, Book 3 of 12, Following on The Stormlight Archive",
                    "Mistborn with novellas, Book 5 of 10, by Jess",
                ]
            frame.rows().map { it.querySelector(".sd-ord-detail")?.textContent } shouldContainExactly
                ["Book 9 of 18 · by Jess", "Book 3 of 12", "Book 5 of 10 · by Jess"]
            frame.rows().map { it.querySelector(".bd-ord-fol")?.textContent } shouldContainExactly
                [null, "Following on The Stormlight Archive", null]
            frame.rows().map { it.getAttribute("href") } shouldContainExactly
                ["/series/cosmere?order=in-world", "/series/cosmere?order=ultimate", "/series/mistborn?order=novellas"]
        }

        [WIDE, PHONE].forEach { width ->
            test("at ${width}px choosing a row opens that order, closes the list and gives focus back to the line") {
                val frame = page(width)
                frame.open()

                frame.rows()[1].click()

                opened shouldContainExactly [ultimate]
                frame.awaitClosed()
                frame.awaitLineFocused()
            }
        }

        test("Escape closes the list and gives focus back to the line") {
            val frame = page()
            frame.open()
            val _ =
                (frame.focused() as HTMLElement).dispatchEvent(
                    KeyboardEvent("keydown", KeyboardEventInit(key = "Escape", bubbles = true, cancelable = true)),
                )

            frame.awaitClosed()
            frame.awaitLineFocused()
            opened.shouldBeEmpty()
        }

        test("on a phone, Escape closes the sheet and gives focus back to the line") {
            val frame = page(PHONE)
            frame.open()
            val _ = frame.find("dialog.bd-ord-panel").dispatchEvent(Event("cancel", EventInit(cancelable = true)))

            frame.awaitClosed()
            frame.awaitLineFocused()
        }

        test("on a phone, a press above the sheet closes it; a press inside it does not") {
            val frame = page(PHONE)
            frame.open()
            val sheet = frame.find("dialog.bd-ord-panel")
            val box = frame.rect(sheet)

            fun press(y: Double) =
                sheet.dispatchEvent(MouseEvent("click", MouseEventInit(bubbles = true, clientX = 20, clientY = y.toInt())))
            val _ = press(box.top + box.height / 2)
            frame.findAll(".bd-ord-panel").size shouldBe 1

            val _ = press(box.top - 20)
            frame.awaitClosed()
            frame.awaitLineFocused()
        }

        test("the list comes after the book's title, so its heading follows the page's") {
            val frame = page()
            frame.open()

            val headings = frame.findAll("h1, h2")
            headings.indexOf(frame.find(".bd-ord-panel .dlg-t")) shouldBeGreaterThan headings.indexOf(frame.find("h1"))
        }

        test("a press outside closes the list, and so does the line itself") {
            val frame = page()
            frame.open()
            val _ = frame.find(".bd-tblock h1").dispatchEvent(PointerEvent("pointerdown", PointerEventInit(bubbles = true)))
            frame.awaitClosed()

            frame.open()
            frame.line().click()
            frame.awaitClosed()
        }

        test("a list whose last order goes while it is open stays closed when another comes") {
            var orders by mutableStateOf([inWorld])
            val frame =
                frames.mount(WIDE) {
                    InShell { testBookDetailPage(state = readyBook(orderLines = [orderLine("mine")], otherOrders = orders)) }
                }
            awaitPresent(frame.host, ".bd-order-more")
            frame.open()
            frame.rows().size shouldBe 1

            orders = []
            frame.awaitClosed()
            orders = [ultimate]
            awaitPresent(frame.host, ".bd-order-more")
            repeat(2) { awaitFrame() }

            frame.findAll(".bd-ord-panel").shouldBeEmpty()
            frame.line().getAttribute("aria-expanded") shouldBe "false"
        }

        test("a wide window hangs the list under the line; a phone docks it to the bottom") {
            val wide = page()
            wide.open()
            wide.rect(wide.find(".bd-ord-panel")).top shouldBeGreaterThanOrEqual wide.rect(wide.line()).bottom

            val phone = page(PHONE)
            phone.open()
            phone.find("dialog.panel-sheet[open]").querySelectorAll(".bd-ord-row").length shouldBe 3
        }

        [SMALL_PHONE, WIDE].forEach { width ->
            test("at ${width}px long names wrap, a long list scrolls inside the panel, and every row is a full target") {
                val many = (1..14).map { otherOrder("o$it", orderName = "$LONG $it", followingOn = "The Stormlight Archive") }
                val frame = page(width, many)
                frame.open()
                val list = frame.find(".bd-ord-panel .sd-ord-list, dialog.panel-sheet .sd-ord-list")

                list.scrollWidth shouldBe list.clientWidth
                (list.scrollHeight > list.clientHeight) shouldBe true
                frame.rows().forEach { row ->
                    val box = frame.rect(row)
                    box.height shouldBeGreaterThanOrEqual TARGET
                    box.right shouldBeLessThanOrEqual width.toDouble()
                }
            }
        }

        test("a row lands on the series page looking at that order, and Back returns to the book") {
            val series = RecordingSeriesDetail()
            val [host, router, composition] =
                mountAt(
                    "/book/b1",
                    openBookDetail = fixedBookDetail(readyBook(otherOrders = [novellas])),
                    openSeriesDetail = series.open,
                )
            try {
                awaitPresent(host, ".bd-order-more")
                (host.querySelector(".bd-order-more") as HTMLElement).click()
                repeat(2) { awaitFrame() }
                (host.querySelector(".bd-ord-row") as HTMLElement).click()
                awaitPresent(host, ".sd")

                router.current.toUrl() shouldBe "/series/mistborn?order=novellas"
                series.requestedIds shouldContainExactly ["mistborn"]
                series.lookedAt shouldContainExactly ["novellas"]

                window.history.back()
                awaitPresent(host, ".bd-order-more")
                router.current.toUrl() shouldBe "/book/b1"
            } finally {
                composition.dispose()
                router.dispose()
                host.remove()
            }
        }
    })
