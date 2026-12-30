package com.calypsan.listenup.web.features.bookdetail

import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.presentation.bookdetail.BookSeriesPath
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.MountRegistry
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.SMALL_PHONE
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitPresent
import com.calypsan.listenup.web.contentOverflow
import com.calypsan.listenup.web.contrast
import com.calypsan.listenup.web.over
import com.calypsan.listenup.web.rgb
import com.calypsan.listenup.web.rgba
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import org.w3c.dom.DOMRect
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList

/** The smallest press target on a page, in px. */
private const val TARGET = 44.0

private const val WIDE = 1280

/** What rounding to whole pixels may move an edge by. */
private const val HALF_PIXEL = 0.5

/** WCAG AA for body text. */
private const val TEXT_CONTRAST = 4.5

/**
 * Where a book sits among reading orders, on Book Detail: a line for each order the reader follows, each opening its
 * own series page, then a quiet count of the others.
 */
class BookOrderLinesTest :
    FunSpec({
        val mounts = MountRegistry()
        val frames = ViewportFrames()
        afterTest {
            mounts.disposeAll()
            frames.disposeAll()
        }

        fun page(
            lines: List<BookOrderLine> = [],
            others: List<BookOrderRow> = [],
            onOpenSeries: (String) -> Unit = {},
        ): HTMLElement =
            mounts.mount {
                testBookDetailPage(
                    state =
                        readyBook(
                            seriesPaths = [BookSeriesPath("era1", "Mistborn Era 1", "3", ancestors = [])],
                            orderLines = lines,
                            otherOrders = others,
                        ),
                    onOpenSeries = onOpenSeries,
                )
            }

        fun HTMLElement.lines() = querySelectorAll(".bd-order").asList().map { it as HTMLElement }

        fun HTMLElement.quietLine() = querySelector(".bd-order-more")?.textContent

        test("a book in no reading order renders no empty group") {
            page().querySelector(".bd-orders") shouldBe null
        }

        test("each followed order is a real button that opens its own series page") {
            val opened = mutableListOf<String>()
            val root =
                page(
                    lines =
                        [
                            orderLine(),
                            orderLine("novellas", "Mistborn with novellas", number = 1, total = 10, seriesId = "mistborn"),
                        ],
                    onOpenSeries = { opened += it },
                )

            root.lines().map { it.textContent } shouldContainExactly
                ["Book 4 of 12 in Ultimate Read Order", "Book 1 of 10 in Mistborn with novellas"]
            root.lines().map { it.tagName }.distinct() shouldBe ["BUTTON"]
            root.lines().forEach { it.click() }
            opened shouldContainExactly ["cosmere", "mistborn"]
        }

        test("an order that holds parts of the book names the next of them, with no number") {
            fun line(vararg parts: String) =
                page(lines = [orderLine().copy(parts = parts.toList())]).lines().single().textContent

            line("The Ferry") shouldBe "The Ferry in Ultimate Read Order"
            line("The Ferry", "Lucky Tom") shouldBe "The Ferry and Lucky Tom in Ultimate Read Order"
            line("The Ferry", "Lucky Tom", "Salt", "Bells") shouldBe
                "The Ferry, Lucky Tom and 2 more in Ultimate Read Order"
        }

        test("the lines sit under the series path, in a group of their own") {
            val group = page(lines = [orderLine()]).querySelector(".bd-orders") as HTMLElement

            group.getAttribute("role") shouldBe "group"
            group.getAttribute("aria-label") shouldBe "Reading orders"
            group.previousElementSibling?.classList?.contains("bd-series") shouldBe true
        }

        test("the quiet line counts the other orders, and says Also only under a followed one") {
            val one = [otherOrder("a")]
            val two = [otherOrder("a"), otherOrder("b")]

            page(lines = [orderLine()], others = two).quietLine() shouldBe "Also in 2 reading orders"
            page(lines = [orderLine()], others = one).quietLine() shouldBe "Also in 1 reading order"
            page(others = two).quietLine() shouldBe "In 2 reading orders"
            page(others = one).quietLine() shouldBe "In 1 reading order"
            page(lines = [orderLine()]).quietLine() shouldBe null
        }

        test("on a wide page the cover sits level with the middle of the words, however many lines there are") {
            val frame =
                frames.mount(WIDE) {
                    InShell {
                        testBookDetailPage(
                            state =
                                readyBook(
                                    orderLines = [orderLine(), orderLine("b", "Mistborn with novellas"), orderLine("c", "By heart")],
                                    otherOrders = [otherOrder("a")],
                                ),
                        )
                    }
                }
            awaitPresent(frame.host, ".bd-order-more")

            fun DOMRect.middle() = (top + bottom) / 2
            val cover = frame.rect(frame.find(".bd-cover"))
            val words = frame.rect(frame.find(".bd-tblock"))

            words.height shouldBeGreaterThanOrEqual cover.height
            abs(cover.middle() - words.middle()) shouldBeLessThanOrEqual HALF_PIXEL
        }

        [SMALL_PHONE, PHONE].forEach { width ->
            test("at ${width}px a long order name wraps inside its line, still a full target") {
                val long = "The complete Cosmere, publication-faithful, with every novella and short story in its place"
                val frame =
                    frames.mount(width) {
                        InShell {
                            testBookDetailPage(
                                state = readyBook(orderLines = [orderLine(orderName = long)], otherOrders = [otherOrder("a")]),
                            )
                        }
                    }
                awaitPresent(frame.host, ".bd-flow")
                val line = frame.rect(frame.find(".bd-order"))

                line.right shouldBeLessThanOrEqual frame.rect(frame.find(".bd-head")).right
                line.height shouldBeGreaterThanOrEqual TARGET
                frame.contentOverflow() shouldBe 0
            }
        }

        [null, "dark"].forEach { theme ->
            test("an order's name reads at 4.5:1 on its tint, in the ${theme ?: "light"} theme") {
                val frame = frames.mount(PHONE) { InShell { testBookDetailPage(state = readyBook(orderLines = [orderLine()])) } }
                awaitPresent(frame.host, ".bd-order")
                if (theme != null) {
                    frame.host.ownerDocument!!
                        .documentElement!!
                        .setAttribute("data-theme", theme)
                }
                val line = frame.find(".bd-order")
                val underTint = rgba(frame.css(line, "background-color"))

                // Opaque, so whatever colour the hero takes from the cover can't lower the contrast.
                underTint.last() shouldBe 1.0
                val ground = over(rgba(frame.css(line, "--coral-soft")), underTint)
                contrast(rgb(frame.css(frame.find(".bd-order em"), "color")), ground) shouldBeGreaterThanOrEqual TEXT_CONTRAST
            }
        }
    })
