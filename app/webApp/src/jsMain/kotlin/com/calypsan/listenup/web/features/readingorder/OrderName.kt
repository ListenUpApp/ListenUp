package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.dom.visibilityState
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.launch
import org.jetbrains.compose.web.dom.Div
import org.w3c.dom.Element
import org.w3c.dom.events.Event

/**
 * An order's name, saved when the reader is done with it and never while they type. Enter and leaving the field save it
 * with [onCommit], which shows a refused name under the field. When the field itself is going (a hidden or closing tab,
 * another page) it saves with [onLeave], whose refusal goes to the app's usual error message.
 *
 * One press can do both: a link pressed straight from the field takes the focus, then the page. So a name [onCommit]
 * was given is given to [onLeave] too, unless it was saved or the reader has done something since its [error] showed.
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
    val leaving = rememberCoroutineScope()
    val commit by rememberUpdatedState(onCommit)
    val leave by rememberUpdatedState(onLeave)
    val shownError by rememberUpdatedState(error)
    typed.read = { draft.text }

    fun leaveDraft() {
        draft.takeLeaving()?.let(leave)
    }

    LaunchedEffect(name) { draft.saved(name) }
    DisposableEffect(Unit) {
        // A hidden tab may never come back, and an unloading one is the last chance.
        // A name already refused under the field needs no second report: the field is still there on coming back.
        val onHide: (Event) -> Unit = { event ->
            val isHiding = event.type == PAGE_HIDE || document.visibilityState == HIDDEN
            if (isHiding && shownError == null) leaveDraft()
        }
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
        ref { element ->
            val page = element.ownerDocument
            val onNextAct: (Event) -> Unit = { if (shownError != null) draft.refusalSeen() }
            ACTS.forEach { page?.addEventListener(it, onNextAct, true) }
            onDispose { ACTS.forEach { page?.removeEventListener(it, onNextAct, true) } }
        }
        onFocusOut { event ->
            // Another window taking the focus leaves the field holding the page's own: the reader has not left it.
            val field = event.target as? Element
            val isLeft = field == null || field.ownerDocument?.activeElement != field
            // A moment later, because taking the page down while the field has the focus says the same: by then this is
            // cancelled, and the name goes the way of a page that closes.
            if (isLeft) leaving.launch { draft.takeUnsaved()?.let(commit) }
        }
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

    /** True while [sent] was committed and the reader may not know what came of it. */
    private var isAnswerOpen = false

    /** The text, the first time it is asked for after changing; null when there is nothing new to save. */
    fun takeUnsaved(): String? =
        text.takeIf { it != (sent ?: savedName) }?.also {
            sent = it
            isAnswerOpen = true
        }

    /** The text to save as the field goes: a new one, or one committed whose answer may never be seen. */
    fun takeLeaving(): String? {
        val leaving = takeUnsaved() ?: sent.takeIf { isAnswerOpen }
        isAnswerOpen = false
        return leaving
    }

    fun refusalSeen() {
        isAnswerOpen = false
    }

    fun saved(name: String) {
        if (name == savedName) return
        val isOwnSave = name == sent?.trim()
        if (!isOwnSave || text == sent) text = name
        savedName = name
        sent = null
        isAnswerOpen = false
    }
}

/** What a reader does next: whatever was on screen before it has been in front of them. */
private val ACTS = ["pointerdown", "keydown"]

private const val VISIBILITY_CHANGE = "visibilitychange"

private const val HIDDEN = "hidden"

private const val PAGE_HIDE = "pagehide"
