package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.dom.visibilityState
import kotlinx.browser.document
import kotlinx.browser.window
import org.jetbrains.compose.web.dom.Div
import org.w3c.dom.events.Event

/**
 * An order's name, saved when the reader is done with it and never while they type. Enter saves it with [onCommit],
 * which shows a refused name under the field. Every way of leaving it saves with [onLeave], whose refusal goes to the
 * app's usual error message: leaving the field, hiding or closing the tab, and the page going.
 *
 * The text is this field's own. It starts again whenever the saved [name] changes, except when that change is the save
 * it asked for landing after the reader has typed on.
 */
@Composable
internal fun OrderName(
    name: String,
    error: AppError?,
    onCommit: (String) -> Unit,
    onLeave: (String) -> Unit,
    onTyping: () -> Unit,
    typed: TypedName,
) {
    val draft = remember { NameDraft(name) }
    val leave by rememberUpdatedState(onLeave)
    typed.read = { draft.text }

    fun leaveDraft() {
        draft.takeUnsaved()?.let(leave)
    }

    LaunchedEffect(name) { draft.saved(name) }
    DisposableEffect(Unit) {
        // A hidden tab may never come back, and an unloading one is the last chance.
        val onHide: (
            Event,
        ) -> Unit = { event -> if (event.type == PAGE_HIDE || document.visibilityState == HIDDEN) leaveDraft() }
        document.addEventListener(VISIBILITY_CHANGE, onHide)
        window.addEventListener(PAGE_HIDE, onHide)
        onDispose {
            document.removeEventListener(VISIBILITY_CHANGE, onHide)
            window.removeEventListener(PAGE_HIDE, onHide)
            typed.read = null
            leaveDraft()
        }
    }

    Div(attrs = {
        classes("ro-name")
        onFocusOut { leaveDraft() }
        onKeyDown { event ->
            // Enter also ends a composition (Japanese, Chinese): that one chooses a word, not the name.
            if (event.key == "Enter" && !event.isComposing) draft.takeUnsaved()?.let(onCommit)
        }
    }) {
        Field(
            label = "Name",
            value = draft.text,
            onInput = { text ->
                draft.text = text
                onTyping()
            },
            errorText = error?.message,
            autocomplete = "off",
        )
    }
}

/** What is in the name field right now, for a control elsewhere on the page that saves it. Null while there is none. */
internal class TypedName {
    var read: (() -> String)? = null
}

/** The name as typed, beside the name as saved and the name last sent to be. */
private class NameDraft(
    private var savedName: String,
) {
    var text by mutableStateOf(savedName)

    private var sent: String? = null

    /** The text, the first time it is asked for after changing; null when there is nothing new to save. */
    fun takeUnsaved(): String? = text.takeIf { it != (sent ?: savedName) }?.also { sent = it }

    fun saved(name: String) {
        if (name == savedName) return
        val isOwnSave = name == sent?.trim()
        if (!isOwnSave || text == sent) text = name
        savedName = name
        sent = null
    }
}

private const val VISIBILITY_CHANGE = "visibilitychange"

private const val HIDDEN = "hidden"

private const val PAGE_HIDE = "pagehide"
