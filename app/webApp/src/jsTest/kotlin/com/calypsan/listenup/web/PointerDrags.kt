package com.calypsan.listenup.web

import kotlinx.browser.window
import kotlinx.coroutines.delay
import org.w3c.dom.HTMLElement
import org.w3c.dom.pointerevents.PointerEvent
import org.w3c.dom.pointerevents.PointerEventInit
import kotlin.math.max

/**
 * A finger, pen or mouse pressed on [target] and moved by hand: `pointerdown` there, `pointermove`s, `pointerup`.
 *
 * Every event is dispatched on [target], as pointer capture would deliver it, and bubbles to its window. A real event's
 * `timeStamp` is when the finger moved, a synthetic one's when it was made, which a busy machine puts off. So each one
 * is stamped here: the moves of one [moveBy] are exactly its `stepMs` apart, and a velocity read from them is the
 * velocity the spec drew.
 */
internal class PointerDrag(
    private val target: HTMLElement,
    private val pointerType: String,
    private val x: Double,
    private var y: Double,
) {
    /** When the finger's next event happens, in the events' own clock. */
    private var atMs = 0.0

    fun down() {
        atMs = window.performance.now()
        dispatch("pointerdown", buttons = 1)
    }

    /** Moves [dy] px (negative is up) in [steps] equal steps, [stepMs] apart. */
    suspend fun moveBy(
        dy: Double,
        steps: Int = 1,
        stepMs: Long = STEP_MS,
    ) {
        // Whatever the spec waited for since the last move, the finger waited too.
        atMs = max(atMs, window.performance.now())
        repeat(steps) {
            y += dy / steps
            dispatch("pointermove", buttons = 1)
            atMs += stepMs
            delay(stepMs)
        }
    }

    /** Moves to [clientY] in [steps] equal steps. */
    suspend fun moveTo(
        clientY: Double,
        steps: Int = 1,
    ) = moveBy(clientY - y, steps)

    fun up() = dispatch("pointerup", buttons = 0)

    private fun dispatch(
        type: String,
        buttons: Int,
    ) {
        val init = js("{}")
        init.pointerId = POINTER_ID
        init.pointerType = pointerType
        init.isPrimary = true
        init.clientX = x
        init.clientY = y
        init.button = 0
        init.buttons = buttons
        init.bubbles = true
        init.cancelable = true
        val event = PointerEvent(type, init.unsafeCast<PointerEventInit>())
        val stamp = js("{}")
        stamp.value = atMs
        js("Object").defineProperty(event, "timeStamp", stamp)
        target.dispatchEvent(event)
    }

    private companion object {
        const val POINTER_ID = 7

        /** One frame at 60 Hz. */
        const val STEP_MS = 16L
    }
}

/** A [pointerType] press at the middle of this element. */
internal fun HTMLElement.press(pointerType: String = "touch"): PointerDrag {
    val box = getBoundingClientRect()
    return PointerDrag(this, pointerType, box.left + box.width / 2, box.top + box.height / 2).apply { down() }
}
