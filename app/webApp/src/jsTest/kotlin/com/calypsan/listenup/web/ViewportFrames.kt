package com.calypsan.listenup.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import com.calypsan.listenup.web.design.WebAppSurface
import com.calypsan.listenup.web.design.isLaidOut
import kotlinx.browser.document
import kotlinx.coroutines.await
import org.jetbrains.compose.web.renderComposable
import org.w3c.dom.css.CSSStyleDeclaration
import org.w3c.dom.css.CSSStyleSheet
import org.w3c.dom.DOMRect
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLIFrameElement
import org.w3c.dom.Window
import org.w3c.dom.asList
import kotlin.js.Promise

/**
 * A composition rendered at a chosen viewport width, with the real design sheet applied.
 *
 * The runner's page is a fixed 1280px wide, and a page cannot resize its own viewport — so every
 * spec that mounts into `document.body` sees the desktop layout and nothing else. An `<iframe>` has
 * a viewport of its own: its media queries answer to ITS width, its `position:fixed` pins to ITS
 * edges, and layout inside it is real. That is what makes "at 320px nothing scrolls sideways" a
 * measurement rather than a hope.
 *
 * The frame's sheet is the runner page's own CSSOM, copied rule for rule, so a phone spec reads the
 * same stylesheet the desktop specs do. The composition itself still runs in this window — only
 * its nodes live in the frame's document — so element wrappers and recomposition behave exactly as
 * they do for [MountRegistry].
 */
internal class ViewportFrames {
    private val mounted = mutableListOf<Pair<HTMLIFrameElement, Composition>>()
    private val handles = mutableListOf<ViewportFrame>()
    private val bare = mutableListOf<HTMLIFrameElement>()

    /**
     * Renders [content] (inside the app surface) into a fresh [width]×[height] frame.
     *
     * [pointer] picks the input the frame's media queries believe in. The runner is a desktop
     * browser with a mouse, and a frame cannot be told otherwise — so [Pointer.Touch] rewrites the
     * copied sheet instead: `(pointer: coarse)` and `(hover: none)` blocks apply, `(pointer: fine)`
     * and `(hover: hover)` blocks do not. Every other rule is untouched.
     */
    fun mount(
        width: Int,
        height: Int = DEFAULT_HEIGHT,
        pointer: Pointer = Pointer.Mouse,
        content: @Composable () -> Unit,
    ): ViewportFrame {
        val [frame, handle] = open(width, height, pointer)
        mounted += frame to renderComposable(root = handle.host) { WebAppSurface { content() } }
        return handle
    }

    /**
     * A fresh [width]×[height] frame with the real sheet and an empty host, for a spec that renders its own
     * composition into it (the whole shell, through `mountAt(into = …)`). The frame goes with [disposeAll]; the
     * composition is the caller's to dispose.
     */
    fun host(
        width: Int,
        height: Int = DEFAULT_HEIGHT,
        pointer: Pointer = Pointer.Mouse,
    ): ViewportFrame {
        val [frame, handle] = open(width, height, pointer)
        bare += frame
        return handle
    }

    private fun open(
        width: Int,
        height: Int,
        pointer: Pointer,
    ): Pair<HTMLIFrameElement, ViewportFrame> {
        val frame = document.createElement("iframe") as HTMLIFrameElement
        frame.style.cssText = "width:${width}px;height:${height}px;border:0;display:block"
        document.body!!.appendChild(frame)

        // A fresh frame's about:blank document is in quirks mode, where the root element is always the
        // viewport's height and every measurement of the document's own overflow reads zero. The app's
        // page declares a doctype; so does the frame, so it lays out and measures as the app does.
        val frameDocument = frame.contentDocument!!
        frameDocument.open()
        frameDocument.write("<!doctype html><html><head></head><body></body></html>")
        frameDocument.close()
        val style = frameDocument.createElement("style")
        style.textContent = if (pointer == Pointer.Touch) asTouchDevice(runnerCss()) else runnerCss()
        frameDocument.head!!.appendChild(style)
        frameDocument.body!!.setAttribute("style", "margin:0")

        // Created in THIS document and adopted by the frame's on append, so the wrapper keeps this
        // window's prototypes and every `as HTMLElement` in the code under test still holds.
        val host = document.createElement("div") as HTMLElement
        frameDocument.body!!.appendChild(host)
        return frame to ViewportFrame(host, frame.contentWindow!!, width, height).also { handles += it }
    }

    /** The frame mounted most recently. */
    fun last(): ViewportFrame = handles.last()

    /** Disposes every composition and removes its frame. Safe to call twice. */
    fun disposeAll() {
        mounted.forEach { [frame, composition] ->
            composition.dispose()
            frame.remove()
        }
        mounted.clear()
        bare.forEach { it.remove() }
        bare.clear()
        handles.clear()
    }

    private companion object {
        /** A phone held upright — tall enough that a bottom bar and a player bar leave content room. */
        const val DEFAULT_HEIGHT = 640
    }
}

private const val WIDE_FACE = "Wide Hanken"

/** One mounted frame: where the content landed, and the window whose viewport it answers to. */
internal class ViewportFrame(
    val host: HTMLElement,
    val window: Window,
    val width: Int,
    val height: Int,
) {
    /** The element matching [selector], or a failure naming the selector. */
    fun find(selector: String): HTMLElement =
        host.ownerDocument!!.querySelector(selector) as? HTMLElement
            ?: error("nothing matches '$selector' in the ${width}px frame")

    /** Every element matching [selector], anywhere in the frame — dialogs included. */
    fun findAll(selector: String): List<HTMLElement> =
        host.ownerDocument!!
            .querySelectorAll(selector)
            .asList()
            .filterIsInstance<HTMLElement>()

    /** The computed style, evaluated against THIS frame's viewport. */
    fun style(element: Element): CSSStyleDeclaration = window.getComputedStyle(element)

    /** One computed property by its CSS name — `position`, `scroll-padding-bottom`. */
    fun css(
        element: Element,
        property: String,
    ): String = style(element).getPropertyValue(property)

    /** Rendered and taking up space: not `display:none` anywhere up the tree. */
    fun isShown(element: HTMLElement): Boolean = isLaidOut(element)

    fun rect(element: Element): DOMRect = element.getBoundingClientRect()

    /**
     * Resolves once every web font the frame's layout has asked for has arrived (or failed), then a frame
     * for the reflow. The sheet's fonts swap in (`font-display: swap`), so a measurement taken before this
     * reads the fallback face's metrics, and on a busy runner that is a different layout every run.
     */
    suspend fun awaitFonts() {
        host.ownerDocument
            .asDynamic()
            .fonts.ready
            .unsafeCast<Promise<Any?>>()
            .await()
        awaitFrame()
    }

    /**
     * Lays the frame out in the fallback faces the sheet names after its web fonts, as a reader sees it
     * before the fonts have arrived, or for good when they never do. Call [awaitFrame] before measuring.
     */
    fun withoutWebFonts() {
        val document = host.ownerDocument!!
        val style = document.createElement("style")
        style.textContent = "* { font-family: ui-sans-serif, system-ui, sans-serif !important; }"
        document.head!!.appendChild(style)
    }

    /**
     * Lays the frame out in a face a third wider than the app's own. Fallback faces differ from one system to the next
     * and some are much wider than others, so this asks on every system what [withoutWebFonts] asks only on some.
     */
    suspend fun withWideFont() {
        val document = host.ownerDocument!!
        // Unchecked: the frame's sheets are instances of its own window's classes, not of this one's.
        val shipped =
            document.styleSheets
                .asList()
                .flatMap { it.unsafeCast<CSSStyleSheet>().cssRules.asList() }
                .map { it.cssText }
                .first { it.startsWith("@font-face") && "Hanken Grotesk" in it }
        val style = document.createElement("style")
        style.textContent =
            shipped.replace("Hanken Grotesk", WIDE_FACE).replace("}", "; size-adjust: 135%; }") +
            " * { font-family: \"$WIDE_FACE\" !important; }"
        document.head!!.appendChild(style)
        val loaded =
            document
                .asDynamic()
                .fonts
                .load("700 1em \"$WIDE_FACE\"")
                .unsafeCast<Promise<Array<dynamic>>>()
                .await()
        check(loaded.isNotEmpty()) { "the wide face did not load, so this would measure a fallback" }
        awaitFrame()
    }

    /** How far the frame's page scrolls sideways. Zero is the only right answer on a phone. */
    fun horizontalOverflow(): Int {
        val root = host.ownerDocument!!.documentElement!!
        return root.scrollWidth - root.clientWidth
    }

    /** How far the frame's page scrolls up and down — for an app shell that owns the viewport, zero. */
    fun verticalOverflow(): Int {
        val root = host.ownerDocument!!.documentElement!!
        return root.scrollHeight - root.clientHeight
    }

    /**
     * Whether a finger landing [reach] px from [element]'s centre, in each of the four directions,
     * still lands on it. This is the browser's own hit test (`elementFromPoint`), so it counts an
     * extended hit area (a pseudo-element) exactly as a tap would, and a neighbour painted over the
     * edge exactly as a tap would too.
     */
    fun takesTapsWithin(
        element: HTMLElement,
        reach: Double,
    ): Boolean {
        // On screen first: `elementFromPoint` sees only the viewport, and in a scrolling page a
        // control below the fold (or under the fixed tab bar) would fail for being out of sight.
        element.asDynamic().scrollIntoView(js("({ block: 'center', inline: 'center' })"))
        val box = rect(element)
        val x = box.left + box.width / 2
        val y = box.top + box.height / 2
        val document = host.ownerDocument!!
        return [x - reach to y, x + reach to y, x to y - reach, x to y + reach].all { [px, py] ->
            val hit = document.elementFromPoint(px, py)
            hit != null && (hit == element || element.contains(hit))
        }
    }
}

/** What a frame's media queries take its input to be. */
internal enum class Pointer {
    /** The runner's own: a fine pointer that can hover. */
    Mouse,

    /** A finger: coarse, and unable to hover. */
    Touch,
}

/**
 * [css] as a touchscreen would apply it. Chromium serialises every media condition in the same
 * canonical form (`(pointer: coarse)`), so a plain replacement is exact.
 */
private fun asTouchDevice(css: String): String =
    css
        .replace("(pointer: coarse)", "all")
        .replace("(hover: none)", "all")
        .replace("(pointer: fine)", "not all")
        .replace("(hover: hover)", "not all")

/** Every rule the runner page has loaded, as one sheet. */
private fun runnerCss(): String {
    val sheets = document.styleSheets
    return (0 until sheets.length)
        .mapNotNull { sheets.item(it) as? CSSStyleSheet }
        .joinToString("\n") { sheet ->
            val rules = sheet.cssRules
            (0 until rules.length).joinToString("\n") { rules.item(it)?.cssText.orEmpty() }
        }
}
