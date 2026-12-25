package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Label
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/** What a [CellsField] holds, and so how its cells look. */
enum class CellsLook(
    internal val inputMode: String,
) {
    /** Digits nobody should read over a shoulder: each is a dot. */
    Pin(inputMode = "numeric"),

    /** Letters and digits in two groups, as another screen shows them. */
    Code(inputMode = "text"),
}

/**
 * [length] cells over one input, which keeps typing, pasting, deleting and the label as the browser has them.
 *
 * The input is text, not a password: a password manager would offer to save a PIN in place of the account's password.
 *
 * @param isLabelHidden for a field whose words above it already say what goes in it. The label is then only spoken.
 * @param note what is happening to what was typed, where [errorText] would be.
 */
@Composable
fun CellsField(
    label: String,
    id: String,
    value: String,
    length: Int,
    look: CellsLook,
    onInput: (String) -> Unit,
    isLabelHidden: Boolean = false,
    enabled: Boolean = true,
    /** Whether what was typed is wrong, rather than only stuck. */
    isWrong: Boolean = true,
    errorText: String? = null,
    note: String? = null,
) {
    Div(attrs = { classes("f-wrap") }) {
        Label(attrs = {
            classes("f-label")
            if (isLabelHidden) classes("sr-only")
            attr("for", id)
        }) { Text(label) }
        Div(attrs = {
            classes("pin-cells")
            if (look == CellsLook.Code) classes("code-cells")
            if (errorText != null && isWrong) classes("err")
            if (!enabled) classes("off")
        }) {
            Cells(value, length, look)
            Input(type = InputType.Text) {
                classes("pin-input")
                value(value)
                attr("id", id)
                attr("inputmode", look.inputMode)
                attr("autocomplete", "off")
                if (look == CellsLook.Code) {
                    attr("autocapitalize", "characters")
                    attr("spellcheck", "false")
                }
                if (!enabled) attr("disabled", "")
                describeField(id, errorText = errorText)
                onInput { event -> onInput(event.value) }
            }
        }
        CellsMessages(id, errorText, note)
    }
}

@Composable
private fun CellsMessages(
    id: String,
    errorText: String?,
    note: String?,
) {
    errorText?.let { message ->
        Div(attrs = {
            classes("f-err")
            attr("id", fieldErrorId(id))
            attr("role", "alert")
        }) { Text(message) }
    }
    note?.let { message ->
        Div(attrs = {
            classes("f-hint")
            attr("role", "status")
        }) { Text(message) }
    }
}

@Composable
private fun Cells(
    value: String,
    length: Int,
    look: CellsLook,
) {
    repeat(length) { index ->
        if (look == CellsLook.Code && index == length / 2) {
            Span(attrs = {
                classes("code-dash")
                attr("aria-hidden", "true")
            })
        }
        Cell(value = value, index = index, look = look)
    }
}

@Composable
private fun Cell(
    value: String,
    index: Int,
    look: CellsLook,
) {
    Span(attrs = {
        classes("pin-cell")
        if (index < value.length) classes("on")
        if (index == value.length) classes("next")
        attr("aria-hidden", "true")
    }) {
        if (look == CellsLook.Code) value.getOrNull(index)?.let { Text(it.toString()) }
    }
}
