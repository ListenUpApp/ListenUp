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
 * An order's name, saved when the reader is done with it and never while they type: on Enter, on leaving the field, and
 * before the page goes, whether to another page or with the tab.
 *
 * The text is this field's own. It starts again whenever the saved [name] changes, except when that change is the save
 * it asked for landing after the reader has typed on.
 */
@Composable
internal fun OrderName(
    name: String,
    error: AppError?,
    onCommit: (String) -> Unit,
    onTyping: () -> Unit,
) {
    val draft = remember { NameDraft(name) }
    val commit by rememberUpdatedState(onCommit)

    fun commitDraft() {
        draft.takeUnsaved()?.let(commit)
    }

    LaunchedEffect(name) { draft.saved(name) }
    DisposableEffect(Unit) {
        // A hidden tab may never come back, and an unloading one is the last chance.
        val onHide: (
            Event,
        ) -> Unit = { event -> if (event.type == PAGE_HIDE || document.visibilityState == HIDDEN) commitDraft() }
        document.addEventListener(VISIBILITY_CHANGE, onHide)
        window.addEventListener(PAGE_HIDE, onHide)
        onDispose {
            document.removeEventListener(VISIBILITY_CHANGE, onHide)
            window.removeEventListener(PAGE_HIDE, onHide)
            commitDraft()
        }
    }

    Div(attrs = {
        classes("ro-name")
        onFocusOut { commitDraft() }
        onKeyDown { event ->
            // Enter also ends a composition (Japanese, Chinese): that one chooses a word, not the name.
            if (event.key == "Enter" && !event.isComposing) commitDraft()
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
