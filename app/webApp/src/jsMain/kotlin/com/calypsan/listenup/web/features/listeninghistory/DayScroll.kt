package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.web.design.SCROLLPORT_SELECTOR
import com.calypsan.listenup.web.design.Scrollport
import com.calypsan.listenup.web.dom.ResizeObserver
import com.calypsan.listenup.web.nav.awaitAnimationFrame
import com.calypsan.listenup.web.nav.watchingReader
import kotlinx.browser.window as browser
import org.w3c.dom.HTMLElement
import org.w3c.dom.asList
import org.w3c.dom.events.Event
import kotlin.math.abs

/** Names a day's card to [DayScroll]: the element that holds it and the space beneath it. */
internal const val DAY_ATTR = "data-day"

/** Marks a month's heading to [DayScroll]. */
internal const val MONTH_ATTR = "data-month"

/**
 * Which days of a long history are drawn, and what keeps the reader's place while they change.
 *
 * [com.calypsan.listenup.web.design.VirtualList] needs every item to be one height. A day is as tall as its listening,
 * so here each card's height is estimated until it has been drawn. When an estimate above the reader proves wrong, the
 * page would jump; [settle] moves the scroll by the same amount before the browser paints, so it does not.
 */
internal class DayScroll(
    private val scrollport: Scrollport,
    private val heights: DayHeights,
    /**
     * The days drawn when the reader left, to start from on Back. Starting anywhere else would measure days they never
     * saw, and move the place they are coming back to. Null starts at the top.
     */
    startsAt: DayWindow? = null,
) {
    /** The days to draw. The first pass has nothing measured, so it draws a screenful. */
    var window: DayWindow by mutableStateOf(startsAt ?: DayWindow(0, FIRST_DAYS))
        private set

    /** [DayHeights.revision] as last drawn: when it moves, the space left for the days not drawn is wrong. */
    private var estimates by mutableIntStateOf(heights.revision)

    /** Whether [offsets] are newer than the space on the page, so a scroll position cannot be read against them yet. */
    private var isAwaitingLayout = false

    private var list: HTMLElement? = null
    private var port: HTMLElement? = null
    private var days: List<HistoryDay> = []
    private var runs: List<MonthRun> = []
    private var offsets = layOut()
    private var place: Place? = null

    /** Lays [days] out as far as is known; read while composing. */
    fun offsetsOf(
        days: List<HistoryDay>,
        runs: List<MonthRun>,
    ): DayOffsets {
        val _ = estimates
        isAwaitingLayout = false
        if (days !== this.days) {
            this.days = days
            this.runs = runs
            offsets = layOut()
        }
        return offsets
    }

    /** Follows the scroll and the size of [element], the list, until the returned call. */
    fun attach(element: HTMLElement): () -> Unit {
        // On the first paint the list is here before the shell has handed over its region.
        val port = scrollport.element ?: element.closest(SCROLLPORT_SELECTOR) as? HTMLElement ?: return {}
        list = element
        this.port = port
        var isPending = false
        val onScroll: (Event) -> Unit = {
            // A read forces a layout, and scrolls arrive faster than frames: one read a frame.
            if (!isPending) {
                isPending = true
                browser.requestAnimationFrame {
                    isPending = false
                    follow()
                }
            }
        }
        val resizes =
            ResizeObserver { _, _ -> settle() }
        port.addEventListener("scroll", onScroll)
        resizes.observe(element)
        resizes.observe(port)
        return {
            port.removeEventListener("scroll", onScroll)
            resizes.disconnect()
            list = null
            this.port = null
        }
    }

    /** Measures what is drawn and puts the day the reader is on back where it was. Call after every change to the list. */
    fun settle() {
        val list = list ?: return
        val port = port ?: return
        val width = list.clientWidth.toDouble()
        // Not laid out: every measurement would read zero.
        if (width == 0.0) return
        heights.atWidth(width)
        val byDate = drawn(list).associateBy { it.getAttribute(DAY_ATTR) }
        val measured =
            days
                .subList(window.first.coerceAtMost(days.size), window.end.coerceAtMost(days.size))
                .mapNotNull { day -> byDate[day.date]?.let { day to it.getBoundingClientRect().height } }
                .toMap()
        val heading = list.querySelector("[$MONTH_ATTR]")?.getBoundingClientRect()?.height
        heights.record(measured, heading)
        offsets = layOut()
        if (estimates != heights.revision) {
            estimates = heights.revision
            isAwaitingLayout = true
        }
        place?.let { kept ->
            val now = byDate[kept.date]?.topIn(list) ?: return@let
            val moved = now - kept.top
            if (abs(moved) >= SETTLED_WITHIN_PX) port.scrollTop += moved
            place = Place(kept.date, now)
        }
        follow()
    }

    /**
     * Scrolls to the day [date] and returns its card, or null when the reader scrolled first. The way there is estimated,
     * so it is corrected as the days around the target are drawn.
     */
    suspend fun goTo(date: String): HTMLElement? {
        val port = port ?: return null
        val index = days.indexOfFirst { it.date == date }.takeIf { it >= 0 } ?: return null
        var settledFrames = 0
        watchingReader(port) { readerMoved ->
            repeat(LANDING_FRAMES) {
                val list = list
                if (list == null || readerMoved()) return null
                val card = drawn(list).firstOrNull { it.getAttribute(DAY_ATTR) == date }
                val target = scrollTopFor(index, card, list, port)
                if (card != null && abs(port.scrollTop - target) < 1) {
                    if (++settledFrames == SETTLED_FRAMES) return card
                } else {
                    settledFrames = 0
                    // The place kept is where the reader was, not where they are being taken.
                    place = null
                    port.scrollTop = target
                }
                awaitAnimationFrame()
            }
        }
        return null
    }

    /** The scroll that brings a day to the top, under its month's heading; the newest day has the page's top above it. */
    private fun scrollTopFor(
        index: Int,
        card: HTMLElement?,
        list: HTMLElement,
        port: HTMLElement,
    ): Double {
        if (index == 0) return 0.0
        val top = list.offsetWithin(port) + (card?.topIn(list) ?: offsets.top(index))
        val isUnderHeading = runs.any { it.isHeaded && index in it.first..it.last }
        val furthest = (port.scrollHeight - port.clientHeight).toDouble()
        return (top - if (isUnderHeading) offsets.headingHeight else 0.0).coerceIn(0.0, furthest.coerceAtLeast(0.0))
    }

    private fun follow() {
        val list = list ?: return
        val port = port ?: return
        // The next settle, once the new space is on the page, comes back here.
        if (isAwaitingLayout) return
        val top = port.scrollTop - list.offsetWithin(port)
        val next = offsets.windowOver(top - OVERSCAN_PX, top + port.clientHeight + OVERSCAN_PX)
        if (next != window) window = next
        notePlace(list, port)
    }

    /** Remembers the first day on screen. Not at the very top: there, new listening should push the rest down. */
    private fun notePlace(
        list: HTMLElement,
        port: HTMLElement,
    ) {
        val top = port.scrollTop - list.offsetWithin(port)
        val card = drawn(list).firstOrNull { it.topIn(list) + it.getBoundingClientRect().height > top + 1 }
        val date = card?.getAttribute(DAY_ATTR)
        place =
            if (card == null || date == null || date == days.firstOrNull()?.date) {
                null
            } else {
                Place(date, card.topIn(list))
            }
    }

    private fun layOut() = DayOffsets(runs, days, heights.heading, heights::of)

    private fun drawn(list: HTMLElement): List<HTMLElement> =
        list.querySelectorAll("[$DAY_ATTR]").asList().filterIsInstance<HTMLElement>()

    /** A day and how far down the list its card starts, whatever the scroll. */
    private class Place(
        val date: String,
        val top: Double,
    )
}

/**
 * How far down [list] this starts. Measured against the list and not the screen, because a page slides into place as it
 * opens, and that slide is no change to the list.
 */
private fun HTMLElement.topIn(list: HTMLElement): Double =
    getBoundingClientRect().top - list.getBoundingClientRect().top

/** How far down [port]'s content this starts, in layout: a parent that is sliding is counted at rest. */
private fun HTMLElement.offsetWithin(port: HTMLElement): Double =
    generateSequence(this) { it.offsetParent as? HTMLElement }
        .takeWhile { it != port }
        .sumOf { it.offsetTop }
        .toDouble()

/** Enough days to fill a tall screen before anything has been measured. */
private const val FIRST_DAYS = 12

/** How far beyond the screen stays drawn, so a quick scroll does not outrun it. */
private const val OVERSCAN_PX = 800.0

/** A scroll position is a whole device pixel; less than this is not a jump. */
private const val SETTLED_WITHIN_PX = 0.5

/** About half a second: the way to a day years back takes a few corrections. */
private const val LANDING_FRAMES = 30

/** The target has to hold this many frames, so a card still being measured is not taken for settled. */
private const val SETTLED_FRAMES = 2
