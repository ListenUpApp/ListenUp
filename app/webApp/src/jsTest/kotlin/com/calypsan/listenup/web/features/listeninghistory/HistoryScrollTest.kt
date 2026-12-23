package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.web.InShell
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.nav.forgetScrollMemory
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.jetbrains.compose.web.dom.Div
import org.w3c.dom.HTMLElement

/** Ten years of daily listening. */
private const val YEARS_OF_DAYS = 3_600

/** The most day cards a phone's screen and its margins above and below should ever need. */
private const val DRAWN_CAP = 24

private fun ViewportFrame.card(date: String): HTMLElement? = findAll("[$DAY_ATTR]").firstOrNull { it.getAttribute(DAY_ATTR) == date }

/** The first day whose card starts on the screen, once the list has caught up with the scroll. */
private suspend fun ViewportFrame.readersDay(): HTMLElement {
    val port = find(".shell-main")
    var seen: HTMLElement? = null
    awaitUntil("a day on the screen") {
        seen =
            findAll("[$DAY_ATTR]").firstOrNull {
                rect(it).top > rect(port).top && rect(it).top < rect(port).top + port.clientHeight
            }
        seen != null
    }
    repeat(2) { awaitFrame() }
    return checkNotNull(seen)
}

private fun ViewportFrame.topOf(date: String): Double =
    rect(checkNotNull(card(date)) { "$date is not drawn" }).top - rect(find(".shell-main")).top

/** A long history draws only what is near the screen, and nothing the reader looks at moves while it does. */
class HistoryScrollTest :
    FunSpec({
        val frames = ViewportFrames()
        beforeTest { forgetScrollMemory() }
        afterTest { frames.disposeAll() }

        fun phone(
            days: List<HistoryDay>,
            openDay: String? = null,
        ) = frames.mount(PHONE, height = 844) {
            InShell { TestHistoryPage(FakeHistory(readyHistory(days, openDay))) }
        }

        test("ten years of listening draw a screenful of days, wherever the reader is") {
            val days = longHistory(YEARS_OF_DAYS)
            val frame = phone(days)
            awaitFrame()
            frame.findAll("[$DAY_ATTR]").size shouldBeLessThan DRAWN_CAP

            frame.find(".shell-main").scrollTop = 1_000_000.0
            awaitUntil("the oldest day to be drawn") { frame.card(days.last().date) != null }
            frame.findAll("[$DAY_ATTR]").size shouldBeLessThan DRAWN_CAP
        }

        test("opened at a day, that day is at the top under its month, with focus on its heading") {
            val days = longHistory(count = 900)
            val asked = days[700].date
            val frame = phone(days, openDay = asked)

            awaitUntil("focus on the day asked for") {
                frame.host.ownerDocument?.activeElement == frame.card(asked)?.querySelector("h2")
            }
            val heading = checkNotNull(frame.card(asked)?.parentElement?.querySelector(".hl-month")) as HTMLElement
            withClue("the month sticks to the top and the day starts beneath it") {
                frame.topOf(asked) shouldBe (frame.rect(heading).height plusOrMinus 2.0)
            }
        }

        test("the day on screen stays put while the days above it are drawn for the first time") {
            val days = longHistory(count = 900)
            val asked = days[700].date
            val frame = phone(days, openDay = asked)
            awaitUntil("the day asked for") {
                frame.host.ownerDocument?.activeElement == frame.card(asked)?.querySelector("h2")
            }
            val port = frame.find(".shell-main")

            // Up through days nobody has drawn: each step moves the day by the step, and by nothing else.
            repeat(12) {
                val watched = frame.readersDay()
                val before = frame.rect(watched).top
                port.scrollTop -= STEP_PX
                awaitFrame()
                awaitFrame()
                frame.rect(watched).top - before shouldBe (STEP_PX plusOrMinus 1.5)
            }
        }

        test("a day opened to its brief plays pushes later days down, not the reader up") {
            val days = longHistory(count = 60)
            val frame = phone(days)
            awaitFrame()
            val port = frame.find(".shell-main")
            port.scrollTop = 1_200.0
            val _ = frame.readersDay()
            val toggle = frame.findAll(".hl-brief").first { frame.rect(it).top > frame.rect(port).top }
            val before = frame.rect(toggle).top

            toggle.click()
            awaitFrame()

            frame.rect(toggle).top shouldBe (before plusOrMinus 1.0)
        }

        test("new listening arriving does not move a reader who is further down") {
            val days = longHistory(count = 60)
            val history = FakeHistory(readyHistory(days.drop(1)))
            val frame = frames.mount(PHONE, height = 844) { InShell { TestHistoryPage(history) } }
            awaitFrame()
            val port = frame.find(".shell-main")
            port.scrollTop = 2_000.0
            val watched = frame.readersDay()
            val date = checkNotNull(watched.getAttribute(DAY_ATTR))
            val before = frame.topOf(date)

            history.state.value = readyHistory(days)
            awaitFrame()
            awaitFrame()

            frame.topOf(date) shouldBe (before plusOrMinus 1.0)
        }

        test("a narrower list keeps the reader's day where it was") {
            val days = longHistory(count = 200)
            val history = FakeHistory(readyHistory(days))
            var isNarrow by mutableStateOf(false)
            val frame =
                frames.mount(PHONE, height = 844) {
                    InShell {
                        Div(attrs = { if (isNarrow) style { property("width", "240px") } }) {
                            TestHistoryPage(history)
                        }
                    }
                }
            awaitFrame()
            val port = frame.find(".shell-main")
            port.scrollTop = 9_000.0
            val _ = frame.readersDay()
            // The day being read may have started above the screen; its top is what holds still, not the next one's.
            val watched = frame.findAll("[$DAY_ATTR]").first { frame.rect(it).bottom > frame.rect(port).top + 1 }
            val date = checkNotNull(watched.getAttribute(DAY_ATTR))
            val before = frame.topOf(date)

            isNarrow = true
            repeat(8) { awaitFrame() }

            frame.topOf(date) shouldBe (before plusOrMinus 2.0)
        }
    })

private const val STEP_PX = 400.0
