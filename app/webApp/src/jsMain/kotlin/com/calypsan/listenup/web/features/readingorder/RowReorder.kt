package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.web.design.focusAsLanding
import com.calypsan.listenup.web.design.isLaidOut
import com.calypsan.listenup.web.dom.focus
import com.calypsan.listenup.web.dom.focusWithoutScrollingOptions
import org.jetbrains.compose.web.attributes.AttrsScope
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.Node
import org.w3c.dom.asList
import org.w3c.dom.events.Event
import org.w3c.dom.events.UIEvent
import org.w3c.dom.pointerevents.PointerEvent
import kotlin.math.min

/**
 * The controls of a row focus can be on, by where they sit in it. Focus follows a row by looking its control up again,
 * because a browser drops focus from an element the list moves.
 */
private enum class RowControl(
    val selector: String,
) {
    Handle(".ro-grip"),
    Up(".ro-acts > :nth-child(1)"),
    Down(".ro-acts > :nth-child(2)"),
    Remove(".ro-acts > :nth-child(3)"),
    Menu(".menu-anchor > button"),
}

/** Where focus is in the list: a control of the row holding [entryId], which is at [index]. */
private data class RowFocus(
    val entryId: String,
    val control: RowControl,
    val index: Int,
)

/** A pointer dragging a row: which one, and how far down the window it is. */
private class RowDrag(
    val pointerId: Int,
    var y: Double,
)

/**
 * Picking a row up and putting it down, by pointer or keyboard, over the shared editor's lift: it moves the rows while
 * one is lifted and saves once, when it is put down. Here are the gesture and the focus.
 *
 * Every lift ends. Letting go, Space or moving on puts the row down; Escape, a gesture the browser takes back, or
 * leaving the page puts it back where it was.
 */
internal class RowReorder(
    private val actions: ReadingOrderEditorActions,
) {
    private var rows: List<OrderedBookRow> = []
    private var lifted: String? = null
    private var list: HTMLElement? = null
    private var heading: HTMLElement? = null
    private var drag: RowDrag? = null
    private var held: RowFocus? = null

    /** The entries the last change brought in. After an Undo, the one that came back, whose id may be new. */
    private var arrived: Set<String> = []

    private var awaitsReturn = false

    /** Whether a pointer holds the lifted row. Scrolling at the edges runs only then. */
    var isDragging by mutableStateOf(false)
        private set

    /** Whether the keyboard holds the lifted row, which then says which keys move it. */
    var isByKeyboard by mutableStateOf(false)
        private set

    // ── What the page tells it ──────────────────────────────────────────────────

    fun show(rows: List<OrderedBookRow>) {
        val before = this.rows.map { it.entryId }
        val now = rows.map { it.entryId }
        if (now != before) {
            arrived = now.toSet() - before.toSet()
            held =
                held?.let { focus -> focus.copy(index = now.indexOf(focus.entryId).takeIf { it >= 0 } ?: focus.index) }
        }
        this.rows = rows
    }

    fun attachList(element: HTMLElement?) {
        list = element
    }

    fun attachHeading(element: HTMLElement?) {
        heading = element
    }

    fun expectReturn() {
        awaitsReturn = true
    }

    // ── Lifting ─────────────────────────────────────────────────────────────────

    /** Space, Enter, or a screen reader's press on a handle: pick the row up, or put it down. */
    fun toggle(entryId: String) {
        val putsDown = isByKeyboard && lifted == entryId
        drop()
        if (!putsDown) {
            isByKeyboard = true
            lifted = entryId
            actions.onLift(entryId)
        }
    }

    /** A key on a handle. True when it meant something here. */
    fun key(
        key: String,
        entryId: String,
    ): Boolean {
        val isLifted = isByKeyboard || drag != null
        when (key) {
            " " -> if (drag == null) toggle(entryId)
            "Escape" -> if (isLifted) cancel() else return false
            "ArrowUp" -> if (isByKeyboard) step(-1) else return false
            "ArrowDown" -> if (isByKeyboard) step(1) else return false
            else -> return false
        }
        return true
    }

    private fun step(by: Int) {
        val target = (liftedIndex() ?: return) + by
        if (target in rows.indices) actions.onMoveLifted(target)
    }

    fun startDrag(
        entryId: String,
        press: PointerEvent,
    ) {
        end(actions.onDrop)
        drag = RowDrag(press.pointerId, press.clientY.toDouble())
        isDragging = true
        lifted = entryId
        actions.onLift(entryId)
        // The list holds the pointer, not the handle: a browser lets go when the element holding it moves, and the
        // handle moves with every step.
        list?.let { capture(it, press.pointerId) }
    }

    fun continueDrag(motion: PointerEvent) {
        val current = drag?.takeIf { it.pointerId == motion.pointerId } ?: return
        current.y = motion.clientY.toDouble()
        followPointer(current)
    }

    fun endDrag(release: PointerEvent) {
        if (drag?.pointerId != release.pointerId) return
        continueDrag(release)
        drop()
    }

    fun abandonDrag(pointerId: Int) {
        if (drag?.pointerId == pointerId) cancel()
    }

    fun drop() = end(actions.onDrop)

    fun cancel() = end(actions.onCancelLift)

    private fun end(how: () -> Unit) {
        if (!isByKeyboard && drag == null) return
        isByKeyboard = false
        isDragging = false
        drag = null
        lifted = null
        how()
    }

    /** Puts the lifted row where the pointer is: under every other row whose middle the pointer has passed. */
    private fun followPointer(current: RowDrag) {
        val from = liftedIndex() ?: return
        val others = rowElements().filter { it.getAttribute(ENTRY_ATTR) != lifted }
        val target =
            others.count { other ->
                val box = other.getBoundingClientRect()
                box.top + box.height / 2 < current.y
            }
        if (target != from) actions.onMoveLifted(target)
    }

    /** One frame of a drag held near the top or bottom of what is visible: the page scrolls, and the row goes with it. */
    fun scrollAtEdge() {
        val current = drag ?: return
        val scroller = list?.closest(".shell-main") as? HTMLElement ?: return
        val view = scroller.ownerDocument?.defaultView ?: return
        val box = scroller.getBoundingClientRect()
        // What the player and the tab bar cover is not somewhere a row can be seen going.
        val covered = view.getComputedStyle(scroller).getPropertyValue("scroll-padding-bottom")
        val bottom = min(box.bottom, view.innerHeight.toDouble()) - (covered.removeSuffix("px").toDoubleOrNull() ?: 0.0)
        val fromTop = current.y - box.top
        val fromBottom = bottom - current.y
        val speed =
            when {
                fromTop < EDGE_PX -> -(1 - fromTop.coerceAtLeast(0.0) / EDGE_PX)
                fromBottom < EDGE_PX -> 1 - fromBottom.coerceAtLeast(0.0) / EDGE_PX
                else -> return
            }
        scroller.scrollTop += speed * MAX_SCROLL_PX
        followPointer(current)
    }

    /** Where the lifted row is in the rows as they are now, which can change under a lift; null once it has gone. */
    private fun liftedIndex(): Int? = rows.indexOfFirst { it.entryId == lifted }.takeIf { it >= 0 }

    // ── Focus ───────────────────────────────────────────────────────────────────

    fun focused(target: Element?) {
        val row = target?.closest(".ro-row") ?: return
        val control = RowControl.entries.firstOrNull { target.matches(".ro-row ${it.selector}") } ?: return
        val entryId = row.getAttribute(ENTRY_ATTR) ?: return
        held = RowFocus(entryId, control, rows.indexOfFirst { it.entryId == entryId })
        awaitsReturn = false
    }

    /**
     * Focus left a control. For [next] outside the list the reader has moved on, and a row they left lifted is put
     * down. No [next] at all is usually the list moving the control, which [followRows] puts right.
     */
    fun blurred(next: Node?) {
        if (next == null || list?.contains(next) == true) return
        held = null
        leftByKeyboard()
    }

    /** The keyboard has gone elsewhere: a row it had lifted is put down. */
    fun leftByKeyboard() {
        if (isByKeyboard) drop()
    }

    /** A press anywhere but on a control of the list: the reader has moved on, even if nothing there takes focus. */
    fun pressed(target: Element?) {
        val isOnHandle = target?.closest(".ro-grip") != null
        if (!isOnHandle) leftByKeyboard()
        if (target == null || list?.contains(target) != true) held = null
    }

    /** Once the rows on screen are the ones [show] was given: focus back to where the reader had it. */
    suspend fun followRows() {
        // A frame first: the browser settles focus after a render, and focus set before that would be undone.
        withFrameNanos { }
        // Taken out somewhere else while it was lifted: there is no row left to put down.
        if (lifted != null && liftedIndex() == null) cancel()
        val element = list ?: heading ?: return
        val returned = rows.firstOrNull { awaitsReturn && it.entryId in arrived }
        // One change only: if the book did not come back with it, a later book arriving must not take focus.
        awaitsReturn = false
        // The toast's Undo may still hold focus on its way out, so a book that came back takes it either way.
        if (returned == null && !isFocusAdrift(element)) return
        val target = if (returned != null) RowFocus(returned.entryId, RowControl.Handle, 0) else held ?: return
        // The row itself, else the one now in its place, else the last.
        val row = rows.firstOrNull { it.entryId == target.entryId } ?: rows.getOrNull(target.index) ?: rows.lastOrNull()
        val control = row?.let { control(it.entryId, target.control) }
        when {
            control == null -> heading?.let(::focusAsLanding)

            // The drag is already scrolling the page its own way.
            isDragging -> control.focus(focusWithoutScrollingOptions())

            else -> control.focus()
        }
    }

    /** [wanted] in [entryId]'s row, or the nearest thing to it that can be used there. */
    private fun control(
        entryId: String,
        wanted: RowControl,
    ): HTMLElement? {
        val row = rowElements().firstOrNull { it.getAttribute(ENTRY_ATTR) == entryId } ?: return null
        val instead =
            when (wanted) {
                RowControl.Up -> RowControl.Down
                RowControl.Down -> RowControl.Up
                else -> RowControl.Menu
            }
        return [wanted, instead, RowControl.Menu, RowControl.Handle]
            .mapNotNull { row.querySelector(it.selector) as? HTMLElement }
            .firstOrNull { !it.hasAttribute("disabled") && isLaidOut(it) }
    }

    private fun rowElements(): List<HTMLElement> =
        list
            ?.children
            ?.asList()
            ?.filterIsInstance<HTMLElement>()
            .orEmpty()
}

/** A [RowReorder] over the rows on screen, with the page's own part in it: scrolling, moving on, leaving. */
@Composable
internal fun rememberRowReorder(
    rows: List<OrderedBookRow>,
    liftedEntryId: String?,
    actions: ReadingOrderEditorActions,
    undoRequest: Int,
): RowReorder {
    val reorder = remember(actions) { RowReorder(actions) }
    reorder.show(rows)

    LaunchedEffect(reorder, undoRequest) { if (undoRequest > 0) reorder.expectReturn() }
    LaunchedEffect(reorder, rows.map { it.entryId }, liftedEntryId) { reorder.followRows() }
    LaunchedEffect(reorder, reorder.isDragging) {
        while (reorder.isDragging) {
            withFrameNanos { }
            reorder.scrollAtEdge()
        }
    }
    DisposableEffect(reorder) { onDispose { reorder.cancel() } }
    return reorder
}

/** The list: it holds the pointer through a drag, and hears where focus goes. */
internal fun AttrsScope<HTMLElement>.rowsIn(reorder: RowReorder) {
    ref { element ->
        reorder.attachList(element)
        // Capture, so a press elsewhere puts a lifted row down before whatever it was on hears of it.
        val onPress: (Event) -> Unit = { event -> reorder.pressed(event.target as? Element) }
        val document = element.ownerDocument
        // The window itself lost focus: no key or Space will follow to end a lift. A drag ends by its own events.
        val onWindowBlur: (Event) -> Unit = { reorder.leftByKeyboard() }
        val view = document?.defaultView
        document?.addEventListener(POINTER_DOWN, onPress, true)
        view?.addEventListener(BLUR, onWindowBlur)
        onDispose {
            document?.removeEventListener(POINTER_DOWN, onPress, true)
            view?.removeEventListener(BLUR, onWindowBlur)
            reorder.attachList(null)
        }
    }
    onFocusIn { event -> reorder.focused(event.target as? Element) }
    onFocusOut { event -> reorder.blurred(event.relatedTarget as? Node) }
    addEventListener("pointermove") { event -> reorder.continueDrag(event.nativeEvent as PointerEvent) }
    addEventListener("pointerup") { event -> reorder.endDrag(event.nativeEvent as PointerEvent) }
    addEventListener("pointercancel") { event -> reorder.abandonDrag((event.nativeEvent as PointerEvent).pointerId) }
    addEventListener("lostpointercapture") { event ->
        // Only the list's own hold: a handle may lose one too, when the list takes the pointer from it.
        val loss = event.nativeEvent as PointerEvent
        if (loss.target == loss.currentTarget) reorder.abandonDrag(loss.pointerId)
    }
}

/** Where focus lands when the list has nothing left to hold it. */
internal fun AttrsScope<HTMLElement>.headingIn(reorder: RowReorder) {
    ref { element ->
        reorder.attachHeading(element)
        onDispose { reorder.attachHeading(null) }
    }
}

/** A row's handle: press and drag it, or focus it and use the keys. */
internal fun AttrsScope<HTMLElement>.handleOf(
    entryId: String,
    reorder: RowReorder,
) {
    addEventListener(POINTER_DOWN) { event ->
        val press = event.nativeEvent as PointerEvent
        if (press.button.toInt() != PRIMARY_BUTTON) return@addEventListener
        press.preventDefault()
        (press.currentTarget as? HTMLElement)?.focus(focusWithoutScrollingOptions())
        reorder.startDrag(entryId, press)
    }
    onKeyDown { event -> if (reorder.key(event.key, entryId)) event.preventDefault() }
    // Some browsers press a button when Space comes up, even when its going down was taken.
    onKeyUp { event -> if (event.key == " ") event.preventDefault() }
    // A pointer's click counts its presses; a key's, or a desktop screen reader's, has none. A touch screen reader's
    // double tap arrives as a pointer press, which starts and ends a drag that goes nowhere: a lift would not help there
    // anyway, with no arrow keys to move it, so the row's ↑ ↓ buttons and its menu are how that reader moves a book.
    onClick { event -> if (event.nativeEvent.unsafeCast<UIEvent>().detail == 0) reorder.toggle(entryId) }
}

/** Whether focus is nowhere, or on something that can no longer be used. */
private fun isFocusAdrift(element: HTMLElement): Boolean {
    val document = element.ownerDocument ?: return false
    val active = document.activeElement ?: return true
    return active == document.body || active.hasAttribute("disabled")
}

/** A pointer that has already gone, or one a spec made up, refuses capture. The drag works without it. */
private fun capture(
    list: HTMLElement,
    pointerId: Int,
) {
    try {
        list.setPointerCapture(pointerId)
    } catch (_: Throwable) {
    }
}

private const val POINTER_DOWN = "pointerdown"

private const val BLUR = "blur"

private const val PRIMARY_BUTTON = 0

/** How near the edge a drag has to be held for the page to scroll under it, and how far it goes each frame at most. */
private const val EDGE_PX = 64.0

private const val MAX_SCROLL_PX = 14.0
