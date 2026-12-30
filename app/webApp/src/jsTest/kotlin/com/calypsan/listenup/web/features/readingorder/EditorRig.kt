package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composition
import com.calypsan.listenup.web.PHONE
import com.calypsan.listenup.web.Pointer
import com.calypsan.listenup.web.ViewportFrame
import com.calypsan.listenup.web.ViewportFrames
import com.calypsan.listenup.web.awaitFrame
import com.calypsan.listenup.web.design.ToastHost
import com.calypsan.listenup.web.design.ToastQueue
import com.calypsan.listenup.web.features.readingorder.FakePartDialog
import com.calypsan.listenup.web.features.readingorder.FakePartStarter
import org.jetbrains.compose.web.renderComposable
import com.calypsan.listenup.web.design.ToastTone
import com.calypsan.listenup.web.features.seriesdetail.CosmereOrders
import com.calypsan.listenup.web.features.seriesdetail.OpenSeriesDetail
import com.calypsan.listenup.web.features.seriesdetail.fixedSeriesDetail
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Router
import kotlinx.browser.window
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
import org.w3c.dom.EventInit
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.KeyboardEventInit

internal const val EDITOR_PATH = "/series/cosmere/order/ultimate"

internal const val WIDE = 1280

/** The editor at its own address inside the whole shell, over a [FakeOrderEditor], driven the way a reader drives it. */
internal class OpenEditor(
    val frame: ViewportFrame,
    val editor: FakeOrderEditor,
    val router: Router,
    val toasts: ToastQueue,
) {
    fun find(selector: String): HTMLElement = frame.find(selector)

    fun findAll(selector: String): List<HTMLElement> = frame.findAll(selector)

    fun named(label: String): HTMLElement = find("[aria-label=\"$label\"]")

    fun button(text: String): HTMLElement =
        findAll("button").firstOrNull { it.textContent?.trim() == text } ?: error("no button says '$text'")

    fun rowTitles(): List<String> = findAll(".ro-row .ro-t").map { it.textContent.orEmpty() }

    fun said(): String = find(".ro [aria-live=assertive]").textContent.orEmpty()

    fun focused(): Element? = frame.host.ownerDocument!!.activeElement

    fun nameField(): HTMLInputElement = find(".ro-name input") as HTMLInputElement

    /** Presses [key] on whatever holds focus, and waits for what it changed. True when the page took the key. */
    suspend fun press(key: String): Boolean {
        val event = KeyboardEvent("keydown", KeyboardEventInit(key = key, bubbles = true, cancelable = true))
        val _ = (focused() as HTMLElement).dispatchEvent(event)
        settle()
        return event.defaultPrevented
    }

    suspend fun click(element: HTMLElement) {
        element.focus()
        element.click()
        settle()
    }

    /** Presses [element] as a pointer does: down, then the field it was in loses focus, then up and the click. */
    suspend fun pointAndClick(element: HTMLElement) {
        val _ = element.dispatchEvent(Event("pointerdown", EventInit(bubbles = true)))
        element.focus()
        settle()
        element.click()
        settle()
    }

    /** The refused name as the reader has been told it: under the field, and in the app's error message. */
    fun timesRefused(): Int = findAll(".ro-name .f-err").size + editor.reported.size

    suspend fun type(text: String) {
        nameField().focus()
        nameField().value = text
        val _ = nameField().dispatchEvent(Event("input", EventInit(bubbles = true)))
        settle()
    }

    suspend fun settle() = repeat(2) { awaitFrame() }

    /** The toasts on screen, wherever they are shown. */
    fun toastsShown(): List<HTMLElement> = findAll(".toast")

    /**
     * Whether a screen reader, or anyone, can reach [element]: an open modal dialog makes everything outside it inert,
     * and a toast must sit in a live region to be said at all.
     */
    fun isReachable(element: HTMLElement): Boolean {
        val modal = findAll("dialog[open]").lastOrNull()
        return (modal == null || modal.contains(element)) &&
            element.closest("[inert]") == null &&
            element.closest("[aria-live]") != null
    }

    suspend fun awaitFocus(element: () -> Element?) =
        withTimeout(2_000) { while (element() == null || focused() != element()) delay(10) }
}

/** Runs [check] on an open editor, then takes the whole shell down and puts the address back. */
internal suspend fun ViewportFrames.onEditor(
    editor: FakeOrderEditor = FakeOrderEditor(),
    width: Int = WIDE,
    height: Int = 900,
    pointer: Pointer = if (width <= PHONE) Pointer.Touch else Pointer.Mouse,
    path: String = EDITOR_PATH,
    openSeriesDetail: OpenSeriesDetail = fixedSeriesDetail(CosmereOrders.ultimate()),
    check: suspend OpenEditor.() -> Unit,
) {
    val address = window.location.pathname + window.location.search
    val frame = host(width, height, pointer)
    val toasts = ToastQueue()
    val [_, router, composition: Composition] =
        mountAt(
            path,
            openSeriesDetail = openSeriesDetail,
            openReadingOrderEditor = editor.open,
            openPartStarter = FakePartStarter().open,
            openPartDialog = FakePartDialog().open,
            onToast = { toasts.show(it, ToastTone.Notice) },
            onActionToast = toasts::showAction,
            into = frame,
            toasts = toasts,
        )
    // The toasts on screen, as the app shows them over the page: an error arriving must not close what is open.
    // Made in the frame's own window, so an `as` cast to this window's HTMLElement would fail.
    val toastHost =
        frame.host.ownerDocument!!
            .createElement("div")
            .unsafeCast<HTMLElement>()
    toastHost.className = "luw"
    frame.host.ownerDocument!!
        .body!!
        .appendChild(toastHost)
    val toastView = renderComposable(root = toastHost) { ToastHost(toasts) }
    try {
        val open = OpenEditor(frame, editor, router, toasts)
        open.settle()
        open.check()
    } finally {
        composition.dispose()
        toastView.dispose()
        toastHost.remove()
        router.dispose()
        window.history.replaceState(null, "", address)
    }
}
