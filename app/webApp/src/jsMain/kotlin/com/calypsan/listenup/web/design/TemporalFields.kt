package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.calypsan.listenup.web.lifecycle.onTabHiding
import org.jetbrains.compose.web.attributes.AttrsScope
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.dom.Input
import org.w3c.dom.HTMLInputElement

/**
 * A calendar-day picker: the browser's own `<input type=date>`, in the field chrome.
 *
 * [value] and [onInput] speak ISO `yyyy-mm-dd`, which is what the element itself speaks — the
 * browser renders it in the reader's locale, and the caller parses it into a `LocalDate`. An empty
 * string is a cleared field, not an error to hide.
 *
 * Every whole date typed is reported as it is typed, for a form that holds a draft; a date left half typed is not
 * reported, and the field goes back to [value] when focus leaves it.
 *
 * [min] and [max] bound the picker. They do not bound a keyboard, so a caller that must refuse a
 * day still checks it.
 */
@Composable
fun DateField(
    label: String,
    value: String,
    onInput: (String) -> Unit,
    min: String? = null,
    max: String? = null,
    id: String? = null,
) {
    val fieldId = rememberFieldId(id)
    FieldFrame(label, fieldId) {
        TemporalInput(
            type = InputType.Date,
            value = value,
            onTyped = { typed -> if (typed is TypedText.Whole) onInput(typed.text) },
            onSettled = {},
        ) {
            attr("id", fieldId)
            min?.let { attr("min", it) }
            max?.let { attr("max", it) }
        }
    }
}

/**
 * A time of day: the browser's own `<input type=time>`, drawn in the reader's locale, over [minuteOfDay].
 *
 * [onSettled] runs once, when the reader is done, and only with a time they changed: they leave the field or press
 * Enter, or the page or the tab goes with them still in it, as after a phone's time picker. Typing `10:45` over `22:00`
 * passes through 13:00 and 22:45, which nobody meant. A time left half typed goes back to [minuteOfDay].
 */
@Composable
fun TimeField(
    label: String,
    minuteOfDay: Int,
    onSettled: (minuteOfDay: Int) -> Unit,
    errorText: String? = null,
    hint: String? = null,
) {
    val fieldId = rememberFieldId(null)
    var typed by remember { mutableStateOf<TypedText?>(null) }
    FieldFrame(label, fieldId, errorText = errorText, hint = hint) {
        TemporalInput(
            type = InputType.Time,
            value = timeValue(minuteOfDay),
            onTyped = { typed = it },
            onSettled = {
                val settled = (typed as? TypedText.Whole)?.let { minuteOfDay(it.text) }
                typed = null
                if (settled != null && settled != minuteOfDay) onSettled(settled)
            },
        ) {
            attr("id", fieldId)
            describeField(fieldId, errorText = errorText, hint = hint)
        }
    }
}

/** What a date or time input holds after a key. */
private sealed interface TypedText {
    /** A complete value in the element's own format, or empty when every part is cleared. */
    data class Whole(
        val text: String,
    ) : TypedText

    /** Some parts filled and others not, which the element reports as no value at all. */
    data object Partial : TypedText
}

/**
 * A date or time input that leaves its text to the browser while someone is typing in it, and shows [value] whenever
 * they are not.
 *
 * ⛔ Not a controlled input. These elements are several small fields, typed one after another, and writing `value` —
 * even the value they already report — resets the part being typed; writing the empty string a half-typed one reports
 * clears every part. A controlled input writes after every key.
 *
 * [onTyped] runs after each change. [onSettled] runs when the reader leaves the field or presses Enter in it, and when
 * the tab is hidden or the field goes with the reader still in it: changed or not, and perhaps twice for one text.
 */
@Composable
private fun TemporalInput(
    type: InputType<String>,
    value: String,
    onTyped: (TypedText) -> Unit,
    onSettled: () -> Unit,
    attrs: AttrsScope<HTMLInputElement>.() -> Unit,
) {
    var isEditing by remember { mutableStateOf(false) }
    // What the element last said, so that a visit that changed nothing reports nothing.
    var reported by remember { mutableStateOf<TypedText?>(null) }
    val report = { element: HTMLInputElement ->
        val now = element.typedText()
        if (now != reported) {
            reported = now
            onTyped(now)
        }
    }
    // Once a part is empty the element's value stays "" and clearing the rest fires no event, so the last word on a
    // field is read as it settles.
    val settle = { element: HTMLInputElement ->
        report(element)
        onSettled()
    }
    val settleIfEditing by rememberUpdatedState { element: HTMLInputElement -> if (isEditing) settle(element) }
    Input(type = type) {
        classes("f-input")
        attrs()
        ref { element ->
            val stopWatchingTab = onTabHiding { settleIfEditing(element) }
            onDispose {
                stopWatchingTab()
                settleIfEditing(element)
            }
        }
        onFocus { event ->
            isEditing = true
            reported = (event.target as HTMLInputElement).typedText()
        }
        onInput { event -> report(event.target) }
        onKeyDown { event -> if (event.key == "Enter") settle(event.target as HTMLInputElement) }
        onBlur { event ->
            settle(event.target as HTMLInputElement)
            isEditing = false
        }
        if (!isEditing) prop({ element: HTMLInputElement, shown: String -> element.value = shown }, value)
    }
}

private fun HTMLInputElement.typedText(): TypedText =
    if (validity.badInput) TypedText.Partial else TypedText.Whole(value)

/** A minute of the day as the time input's value: always 24-hour `HH:MM`, whatever the reader's locale draws. */
internal fun timeValue(minuteOfDay: Int): String {
    val hour = (minuteOfDay / MINUTES_PER_HOUR).toString().padStart(2, '0')
    val minute = (minuteOfDay % MINUTES_PER_HOUR).toString().padStart(2, '0')
    return "$hour:$minute"
}

/** The time input's `HH:MM` (seconds, if a browser adds them, ignored) as a minute of the day; null for anything else. */
internal fun minuteOfDay(raw: String): Int? {
    val parts = raw.split(':')
    val hour = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0 until HOURS_PER_DAY } ?: return null
    val minute = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0 until MINUTES_PER_HOUR } ?: return null
    return hour * MINUTES_PER_HOUR + minute
}

private const val MINUTES_PER_HOUR = 60

private const val HOURS_PER_DAY = 24
