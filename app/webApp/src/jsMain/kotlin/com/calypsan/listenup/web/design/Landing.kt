package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.web.nav.awaitAnimationFrame
import com.calypsan.listenup.web.nav.focusWithoutScroll
import com.calypsan.listenup.web.nav.watchingReader
import kotlinx.browser.window
import kotlinx.coroutines.delay
import org.jetbrains.compose.web.dom.Div
import org.w3c.dom.HTMLElement
import kotlin.math.abs

/**
 * One arrival at one row of a page: the row whose [LandingRow] carries [anchor] comes into view, lights up for a
 * moment and takes focus, so a reader sent here sees, and hears, what they came for.
 *
 * It happens once. A landing is spent when its row lights, when the reader takes the page over before the row has
 * appeared, or when the row has not come in time; the page is then simply open. [name] is what a screen reader calls
 * the row; [rowWaitMs] is how long the page may take to bring it.
 */
class Landing(
    val anchor: String,
    val name: String,
    private val rowWaitMs: Long = ROW_WAIT_MS,
) {
    /** Whether the row is lit right now. */
    internal var isLit by mutableStateOf(false)
        private set

    private var isSpent = false

    /** Lands on [row], inside the scroller [port] if the shell has one. Nothing happens if this landing is spent. */
    internal suspend fun landOn(
        row: HTMLElement,
        port: HTMLElement?,
    ) {
        if (isSpent) return
        isSpent = true
        focusWithoutScroll(row)
        isLit = true
        try {
            if (port == null) {
                row.scrollIntoView()
                delay(LIT_MS)
            } else {
                port.holdInUpperThird(row)
            }
        } finally {
            isLit = false
        }
    }

    /**
     * Waits for the row, and gives up once the reader acts or the row is too late. A key counts wherever it is pressed:
     * choosing a result can leave focus on the body, and a Tab from there is the reader's own way into the page.
     */
    internal suspend fun waitForRow(port: HTMLElement?) {
        if (port == null) {
            delay(rowWaitMs)
        } else {
            watchingReader(port, keysFrom = port.ownerDocument ?: port) { readerMoved ->
                val deadline = window.performance.now() + rowWaitMs
                while (!isSpent && !readerMoved() && window.performance.now() < deadline) delay(ROW_POLL_MS)
            }
        }
        isSpent = true
    }
}

/** The landing the page around here was opened with, if it was. */
val LocalLanding = compositionLocalOf<Landing?> { null }

/** Renders [content] as a page opened at [landing]; with none it is only the page. */
@Composable
fun LandingPage(
    landing: Landing?,
    content: @Composable () -> Unit,
) {
    val scrollport = LocalScrollport.current
    LaunchedEffect(landing) { landing?.waitForRow(scrollport?.element) }
    CompositionLocalProvider(LocalLanding provides landing) { content() }
}

/**
 * A row a [Landing] can lead to. It is the row's own element, drawn with [rowClasses]; with none it stacks what it
 * holds and adds nothing of its own.
 *
 * Focus goes to the row, not to the control in it: the key press that led here must not also work a button.
 */
@Composable
fun LandingRow(
    anchor: String,
    vararg rowClasses: String,
    content: @Composable () -> Unit,
) {
    val landing = LocalLanding.current?.takeIf { it.anchor == anchor }
    val scrollport = LocalScrollport.current
    var row by remember { mutableStateOf<HTMLElement?>(null) }
    Div(attrs = {
        classes("land")
        if (rowClasses.isEmpty()) classes("land-stack") else classes(*rowClasses)
        if (landing?.isLit == true) classes("is-lit")
        attr(LANDING_ANCHOR, anchor)
        landing?.let {
            attr("role", "group")
            attr("aria-label", it.name)
            attr("tabindex", "-1")
        }
        ref { element ->
            row = element
            onDispose { row = null }
        }
    }) { content() }
    // Read here, not in the effect: an effect started before the element was there would otherwise find it by the time
    // it runs, land, and be cancelled a frame later by the restart the element's arrival causes.
    val element = row
    LaunchedEffect(landing, element) {
        if (element != null) landing?.landOn(element, scrollport?.element)
    }
}

/**
 * Keeps [row] in this scroller's upper third for as long as it is lit: what loads above it would otherwise push it
 * away. The reader's own scrolling always wins.
 */
private suspend fun HTMLElement.holdInUpperThird(row: HTMLElement) {
    val port = this
    watchingReader(port) { readerMoved ->
        val settle = {
            val top = row.getBoundingClientRect().top - port.getBoundingClientRect().top
            val away = top - port.clientHeight * ROW_TOP
            if (!readerMoved() && abs(away) > 1.0) port.scrollTop += away
        }
        // The light's time starts once it has been painted, so a page still busy drawing itself doesn't use it up. A
        // frame's callbacks run before its paint, so the second is the first to follow one.
        repeat(2) {
            settle()
            awaitAnimationFrame()
        }
        val end = window.performance.now() + LIT_MS
        while (window.performance.now() < end) {
            settle()
            awaitAnimationFrame()
        }
    }
}

/** The attribute a row's anchor is written in. */
internal const val LANDING_ANCHOR = "data-landing"

/** How long the row stays lit. */
internal const val LIT_MS = 1_500L

/** Longer than one call to the server may take (`RpcChannel`'s 15 s), so a row that waits for a slow answer still lands. */
private const val ROW_WAIT_MS = 20_000L

private const val ROW_POLL_MS = 50L

/** Where the row's top comes to rest, as a share of the scroller's height. */
private const val ROW_TOP = 0.2
