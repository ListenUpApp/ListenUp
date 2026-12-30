package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.attributes.onSubmit
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Form
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Text
import kotlinx.browser.window
import org.w3c.dom.HTMLDialogElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.MouseEvent

/**
 * The modal shell every dialog in the app is built on: a real `<dialog>` opened with `showModal()`.
 *
 * That method, not the `open` attribute, is what buys the three behaviours a hand-rolled modal has
 * to reimplement — focus is trapped inside it, the page behind goes inert, and Escape closes it. A
 * `div` with `role="dialog"` looks the same and does none of that unless someone writes it, and the
 * someone is always in a hurry.
 *
 * Lifted out of [ConfirmDialog] when Categories needed four dialogs that ask for a *value* rather
 * than a yes or no. Two copies of the `showModal`/`close`-listener/`onDispose` dance is two places
 * for the focus trap or the Escape wiring to be subtly wrong, and the wrong one is the one nobody
 * tests.
 *
 * The caller supplies the whole body below the title, including its own actions row — that is the
 * only difference between a confirm and a form, and it is not worth a second shell.
 *
 * [panelClass] sits beside `dlg` for a dialog with its own width or layout — the player panels, the
 * command palette. It also names the heading's id, so a panel opened from inside another (a picker
 * over Now Playing) cannot collide with the one beneath it.
 *
 * [showTitle] false is for a surface whose field says what it is (the command palette): the title
 * then names the dialog through `aria-label` instead of a heading nobody sees.
 *
 * [extraClass] is a second class that does not name the heading's id: a variant of the panel's look, such as the
 * player's bottom sheet (`panel-sheet`). [headerAction] shares a row with the heading (`.dlg-head`), for a panel whose
 * way out sits beside its title rather than at its foot.
 *
 * Escape asks the caller rather than closing: the native `cancel` is refused and [onDismiss] runs,
 * so a dialog holding unsaved work can ask before it goes. A second Escape in a row closes it whatever the page says;
 * [onDismiss] is asked then too, and a dialog it leaves [open] is shown again as it was.
 *
 * Closing hands focus back to whatever opened it — Cancel, Escape and the confirming verb alike. The
 * dialog is torn down rather than closed in place, so the browser's own restore never runs, and focus
 * fell to `<body>`: the reader's next Tab started again from the top of the page. When the opener has
 * gone (the verb removed it), focus goes to the heading of the section it was in.
 */
@Composable
fun ModalDialog(
    open: Boolean,
    title: String,
    onDismiss: () -> Unit,
    panelClass: String? = null,
    showTitle: Boolean = true,
    extraClass: String? = null,
    headerAction: (@Composable () -> Unit)? = null,
    /** A picture before the heading. */
    headerStart: (@Composable () -> Unit)? = null,
    /** A panel you visit and leave closes on a press outside it, as its popover does; a question waits for an answer. */
    dismissOnOutsidePress: Boolean = false,
    content: @Composable () -> Unit,
) {
    if (!open) return

    val titleId = panelClass?.let { "$it-title" } ?: DIALOG_TITLE_ID
    // `ref` runs once per element, so a listener registered there would keep the FIRST
    // composition's `onDismiss` for the dialog's whole life — a rule like "ask before discarding
    // a changed draft" would be judged against the draft as it opened.
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    // Everything outside a modal dialog is inert, the page's toasts too, so an error or a confirmation that arrives
    // while this is open shows inside it.
    val toasts = LocalToastQueue.current
    val toastHolder = remember { Any() }
    DisposableEffect(toasts) {
        toasts?.enter(toastHolder)
        onDispose { toasts?.leave(toastHolder) }
    }

    // The dialog the browser closed is still on the page, inert and unseen, until the caller answers. An answer that keeps
    // it is an effect here; one that lets it go takes this effect with it.
    var closesByBrowser by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf<ShownDialog?>(null) }

    Dialog(attrs = {
        classes("dlg")
        panelClass?.let { classes(it) }
        extraClass?.let { classes(it) }
        if (showTitle) attr("aria-labelledby", titleId) else attr("aria-label", title)
        ref { element ->
            val dialog =
                ShownDialog(
                    dialog = element as HTMLDialogElement,
                    onDismiss = { currentOnDismiss() },
                    onClosedByBrowser = { closesByBrowser++ },
                    dismissOnOutsidePress = dismissOnOutsidePress,
                )
            shown = dialog
            onDispose { dialog.tearDown() }
        }
    }) {
        DisposableEffect(closesByBrowser) {
            if (closesByBrowser > 0) shown?.showAgain()
            onDispose {}
        }
        Div(attrs = { classes("dlg-body") }) {
            val heading: @Composable () -> Unit = {
                H2(attrs = {
                    classes("dlg-t")
                    attr("id", titleId)
                }) { Text(title) }
            }
            when {
                showTitle && (headerAction != null || headerStart != null) -> {
                    Div(attrs = {
                        classes("dlg-head")
                        if (headerStart != null) classes("pictured")
                    }) {
                        headerStart?.invoke()
                        heading()
                        headerAction?.invoke()
                    }
                }

                showTitle -> {
                    heading()
                }

                else -> {
                    headerAction?.invoke()
                }
            }
            content()
        }
        toasts?.let { ToastHost(it, holder = toastHolder) }
    }
}

/**
 * [dialog] on screen, from `showModal()` to [tearDown], turning each way a reader or the browser closes one into a
 * question for [onDismiss].
 *
 * [onClosedByBrowser] follows the question when the browser had already closed the dialog. If the answer leaves it open,
 * [showAgain] puts it back.
 */
private class ShownDialog(
    private val dialog: HTMLDialogElement,
    onDismiss: () -> Unit,
    onClosedByBrowser: () -> Unit,
    dismissOnOutsidePress: Boolean,
) {
    private val returnTo = FocusReturn.from(dialog)
    private var lastFocused: HTMLElement? = null

    // Escape fires `cancel`, then `close`. Refusing the `cancel` keeps the dialog open and hands the
    // decision to the caller's dismiss rule, which either closes it (`open = false`) or asks first
    // ("Discard your changes?").
    //
    // The browser lets a page refuse only once until the reader does something else: the next Escape's
    // `cancel` cannot be refused, and the `close` behind it is the one that asks.
    private val onCancel: (Event) -> Unit = { event ->
        if (event.cancelable) {
            event.preventDefault()
            onDismiss()
        }
    }

    private val onClose: (Event) -> Unit = {
        onDismiss()
        onClosedByBrowser()
    }

    private val onFocusIn: (Event) -> Unit = { event -> lastFocused = event.target as? HTMLElement }

    // A press on the backdrop lands on the dialog itself, outside its box. So does the click that ends a selection
    // dragged out of one of its fields, which began inside and is no press outside.
    private var beganInside = false
    private val onPressStart: (Event) -> Unit = { event -> beganInside = event.target != dialog }

    private val onPress: (Event) -> Unit = { event ->
        if (!beganInside && event.target == dialog && (event as MouseEvent).isOutside(dialog)) onDismiss()
    }

    init {
        if (!dialog.open) dialog.showModal()
        dialog.addEventListener("cancel", onCancel)
        dialog.addEventListener("close", onClose)
        dialog.addEventListener("focusin", onFocusIn)
        if (dismissOnOutsidePress) {
            dialog.addEventListener("mousedown", onPressStart)
            dialog.addEventListener("click", onPress)
        }
    }

    /** Shows the dialog again, with focus where it was unless the caller has since taken that away. */
    fun showAgain() {
        if (dialog.open) return
        val focused = lastFocused
        dialog.showModal()
        if (focused != null && dialog.contains(focused)) focused.focus()
    }

    fun tearDown() {
        dialog.removeEventListener("cancel", onCancel)
        dialog.removeEventListener("close", onClose)
        dialog.removeEventListener("focusin", onFocusIn)
        dialog.removeEventListener("mousedown", onPressStart)
        dialog.removeEventListener("click", onPress)
        if (dialog.open) dialog.close()
        returnTo.restore()
    }
}

/** Where focus was when a dialog opened, and where it goes back to when it closes. */
private class FocusReturn(
    private val opener: HTMLElement?,
    private val sectionHeading: HTMLElement?,
) {
    /**
     * After the update that closed the dialog has landed — the verb may remove its own opener in that
     * same update — and only if focus is then nowhere: focus something else took on purpose stays.
     */
    fun restore() {
        window.setTimeout({
            val anchor = opener ?: return@setTimeout
            if (!focusIsLost(anchor)) return@setTimeout
            when {
                opener.isConnected -> opener.focus()
                sectionHeading?.isConnected == true -> focusAsLanding(sectionHeading)
            }
        }, 0)
    }

    companion object {
        fun from(dialog: HTMLDialogElement): FocusReturn {
            val document = dialog.ownerDocument
            val opener = (document?.activeElement as? HTMLElement)?.takeIf { it != document.body }
            val heading = opener?.closest("section")?.querySelector("h1, h2, h3") as? HTMLElement
            return FocusReturn(opener, heading)
        }
    }
}

/**
 * A dialog's Cancel and its verb.
 *
 * Cancel is first in the DOM so it takes initial focus: the safe choice should be the one a hurried
 * Return keypress lands on. [confirmLabel] is the verb rather than "OK" — someone reading only the
 * buttons should still know what is about to happen.
 *
 * [confirmEnabled] false renders a genuinely `disabled` button. The alternative is accepting the
 * press and letting the server refuse, which arrives as a toast over a dialog still holding the
 * same unusable input.
 *
 * [submit] is for actions inside a [DialogForm]: the verb becomes the form's submit button and
 * [onConfirm] is not called from here — the form's submit is the one path, for a click and for
 * Enter alike. Keeping a click handler as well would fire the action twice for a click.
 */
@Composable
fun DialogActions(
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmEnabled: Boolean = true,
    confirmKind: ButtonKind = ButtonKind.Primary,
    submit: Boolean = false,
    /** The work is running: both buttons refuse a press but stay focusable, so focus is not lost under the reader. */
    busy: Boolean = false,
) {
    Div(attrs = { classes("dlg-actions") }) {
        Button(kind = ButtonKind.Secondary, onClick = { onDismiss() }, pressable = !busy) { Text("Cancel") }
        Button(
            kind = confirmKind,
            onClick = { if (confirmEnabled && !submit) onConfirm() },
            enabled = confirmEnabled,
            submit = submit,
            pressable = !busy,
        ) { Text(confirmLabel) }
    }
}

/**
 * A dialog's field and its actions as a real `<form>`, so Enter in the field does what the verb
 * does — the browser's implicit submission, which no key listener reproduces. Pair it with
 * `DialogActions(submit = true)`; a form with no submit button gives Enter nothing to press.
 *
 * [onSubmit] runs only while [enabled]: Enter must not do what the disabled verb would refuse.
 * The form lays its children out as if it were not there (`display: contents`), so the dialog's
 * spacing is unchanged.
 */
@Composable
fun DialogForm(
    enabled: Boolean,
    onSubmit: () -> Unit,
    content: @Composable () -> Unit,
) {
    val submit = onSubmit
    Form(attrs = {
        classes("dlg-form")
        // `this.` is load-bearing: the parameter `onSubmit` shadows the attribute builder's.
        this.onSubmit { event ->
            event.preventDefault()
            if (enabled) submit()
        }
    }) { content() }
}

/** A paragraph inside a dialog: what the thing about to happen actually does. */
@Composable
fun DialogText(text: String) {
    P(attrs = { classes("dlg-p") }) { Text(text) }
}

/**
 * Shared by every dialog, because only one is ever open: `showModal()` makes the rest of the page
 * inert, so a second dialog cannot be reached to open it.
 */
internal const val DIALOG_TITLE_ID = "lu-dialog-title"

private fun MouseEvent.isOutside(element: HTMLElement): Boolean {
    val box = element.getBoundingClientRect()
    return clientX < box.left || clientX > box.right || clientY < box.top || clientY > box.bottom
}
