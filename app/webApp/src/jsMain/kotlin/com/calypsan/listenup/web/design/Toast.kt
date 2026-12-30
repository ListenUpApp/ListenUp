package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.api.error.serverReference
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import kotlinx.coroutines.delay
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What a toast is reporting. Drives the dot's colour and the element's ARIA role, nothing else. */
enum class ToastTone {
    /** Something happened that you asked for. Announced politely. */
    Notice,

    /** Something failed. Announced immediately, because nothing else on the page will say so. */
    Failure,
}

/**
 * One live toast.
 *
 * [id] rather than text is what dismisses and keys it: two failures can carry identical copy —
 * the `message` on an [AppError] is a per-subtype constant, so identical text is the *normal*
 * case for two of the same failure — and dismissing by text would take both.
 */
class ToastMessage(
    val id: Long,
    val text: String,
    val tone: ToastTone,
    val action: ToastAction? = null,
) {
    /** When this was first on screen. Null until it is. */
    internal var shownFrom: TimeMark? = null

    /** When a notice's time began, kept here so that moving it into a dialog or out again does not start it over. */
    internal var retiringFrom: TimeMark? = null

    /** Whether it has been on screen long enough for a screen reader to have picked it up. */
    internal val hasBeenSaid: Boolean get() = shownFrom?.let { it.elapsedNow() >= SAID_AFTER } == true
}

/**
 * The one thing a toast can offer to do — Undo after a one-tap pick, Try again after a sync that did
 * not land. Pressing it runs [onAction] and takes the toast away: the offer has been answered. So does closing the
 * toast by its ✕, which runs [onDismiss].
 *
 * [spokenLabel] names the button for a screen reader where [label] alone doesn't say what it does. It starts with [label],
 * so that saying what is on the button still presses it.
 */
class ToastAction(
    val label: String,
    val onDismiss: () -> Unit = {},
    val spokenLabel: String? = null,
    val onAction: () -> Unit,
)

/** Takes one toast down. Does nothing once it has gone. */
typealias DismissToast = () -> Unit

/** Shows a toast that carries a [ToastAction]: how a page reaches the shell's [ToastQueue] for one. */
fun interface ShowActionToast {
    /** Ignorable: only a page whose offer can go stale before the reader answers it has to take the toast down. */
    @IgnorableReturnValue
    operator fun invoke(
        text: String,
        tone: ToastTone,
        action: ToastAction,
    ): DismissToast
}

/**
 * The live toasts, and the rules for how they come and go.
 *
 * A plain state holder rather than a `Channel` or a `SharedFlow`: toasts are not events to be
 * delivered exactly once, they are a small list that is currently on screen, and everything
 * interesting about them ([MAX_VISIBLE], the duplicate rule) is a statement about that list.
 * Kept out of composition so those rules can be tested without a DOM.
 */
class ToastQueue {
    var messages: List<ToastMessage> by mutableStateOf([])
        private set

    private var nextId = 0L

    /**
     * Shows [text], and returns the id it was given — or the id of the toast already saying it.
     *
     * Two rules, both about not shouting. A repeated failure is common and boring: a retry loop,
     * or a sync that fails once per attempt, emits the same `AppError.message` over and over, and
     * three identical lines stacked up tells the reader nothing the first did not. And the stack
     * is capped, because a toast tower is just an error page with worse manners — past
     * [MAX_VISIBLE] the oldest that offers nothing goes, since the newest failure is the one still
     * happening. One with a [ToastAction] stays until it is answered: Undo may be the only way back.
     * So the stack is taller than the cap only while offers fill it.
     *
     * Ignorable: the id is only for a caller that dismisses the toast itself; most let it time out.
     */
    @IgnorableReturnValue
    fun show(
        text: String,
        tone: ToastTone,
        action: ToastAction? = null,
    ): Long {
        messages.lastOrNull()?.let { newest ->
            if (newest.text == text && newest.tone == tone) return newest.id
        }
        val id = nextId++
        val retired = if (messages.size < MAX_VISIBLE) null else messages.firstOrNull { it.action == null }
        messages = messages.filter { it !== retired } + ToastMessage(id, text, tone, action)
        return id
    }

    /** Shows [text] offering [action], and returns the way to take that toast down: what a [ShowActionToast] does. */
    @IgnorableReturnValue
    fun showAction(
        text: String,
        tone: ToastTone,
        action: ToastAction,
    ): DismissToast {
        val id = show(text, tone, action)
        return { dismiss(id) }
    }

    /**
     * The modal dialogs open now, innermost last. `showModal()` makes everything outside the innermost one inert, the
     * page's toasts included: nobody would hear a toast there or reach its button. So that dialog shows them instead.
     */
    internal var dialogs: List<Any> by mutableStateOf([])
        private set

    /** A modal dialog has opened: the toasts show inside it, as [holder], until it [leaves][leave]. */
    internal fun enter(holder: Any) {
        dialogs = dialogs + holder
    }

    internal fun leave(holder: Any) {
        dialogs = dialogs - holder
    }

    /** Removes the toast with [id]. A no-op if it has already gone — expiry and a click can race. */
    fun dismiss(id: Long) {
        messages = messages.filterNot { it.id == id }
    }
}

/** The app's toasts, for a modal dialog to show inside itself. Null where there is no app around the dialog. */
val LocalToastQueue = compositionLocalOf<ToastQueue?> { null }

/**
 * Renders [queue] over the page, and retires each notice on a timer.
 *
 * New toasts go in ONE polite live region, mounted before any toast arrives and never taken down. A
 * region inserted together with its words is announced unreliably — for `status`, often not at all —
 * so a notice is said because it is added to a region the screen reader is already watching. A
 * failure also carries `role="alert"`, the one insertion screen readers reliably interrupt for.
 *
 * A dialog opening or closing moves the toasts to another host, which puts them on the page again. Those
 * already said go outside the live region and carry no role there, so they are not said a second time.
 *
 * Nothing that carries a [ToastAction] times out, and neither does a [ToastTone.Failure]. Undo after a
 * one-press pick is the only way back from it, and an offer that vanished after seven seconds was gone
 * before a keyboard reader on the next page could reach it, or a screen reader's queue got to it
 * (WCAG 2.2.1). The stack cap in [ToastQueue] keeps failures from piling up instead, and never takes an offer. A plain
 * [ToastTone.Notice] only confirms what the reader just did, so it still retires itself — but not
 * while the pointer or keyboard focus is on it, since that is someone in the middle of reading it.
 *
 * The timer lives here rather than in [ToastQueue] so the queue stays a plain, testable object:
 * one effect per toast, keyed on its id and whether it is held, which cancels itself when the toast
 * leaves for any other reason. [noticeLifetimeMs] exists for specs; the app uses the default.
 */
@Composable
fun ToastHost(
    queue: ToastQueue,
    noticeLifetimeMs: Long = TOAST_LIFETIME_MS,
    /** The modal dialog this host is inside, or null for the page's own. Only the innermost open one shows toasts. */
    holder: Any? = null,
) {
    val isShowing = queue.dialogs.lastOrNull() === holder
    var held by remember(isShowing) { mutableStateOf(emptySet<Long>()) }
    // Settled once, as this host takes over: a toast must not change place, and so be put on the page again, later.
    val said = remember(isShowing) { queue.messages.filter { it.hasBeenSaid }.map { it.id } }
    val [moved, new] = (if (isShowing) queue.messages else []).partition { it.id in said }

    val items: @Composable (List<ToastMessage>, Boolean) -> Unit = { messages, isNew ->
        messages.forEach { message ->
            key(message.id) {
                ToastItem(
                    message = message,
                    queue = queue,
                    noticeLifetimeMs = noticeLifetimeMs,
                    isNew = isNew,
                    isHeld = message.id in held,
                    onHold = { isHeld -> held = if (isHeld) held + message.id else held - message.id },
                )
            }
        }
    }
    Div(attrs = {
        classes("toastwrap")
        // The page docks its bars above the toasts, which may stand for good. A dialog's own toasts are inside it.
        if (holder == null) publishHeightAs("--toasts-h")
    }) {
        if (moved.isNotEmpty()) Div(attrs = { classes("toasts") }) { items(moved, false) }
        Div(attrs = {
            classes("toasts", "toasts-new")
            attr("aria-live", "polite")
        }) { items(new, true) }
    }
}

/** One toast: its words, its action, its dismiss button, and the timer that retires a notice nobody is holding. */
@Composable
private fun ToastItem(
    message: ToastMessage,
    queue: ToastQueue,
    noticeLifetimeMs: Long,
    /** False for one that was said before it moved here. */
    isNew: Boolean,
    isHeld: Boolean,
    onHold: (Boolean) -> Unit,
) {
    SideEffect { if (message.shownFrom == null) message.shownFrom = TimeSource.Monotonic.markNow() }
    if (message.tone == ToastTone.Notice && message.action == null) {
        LaunchedEffect(message.id, isHeld) {
            if (isHeld) {
                message.retiringFrom = null
                return@LaunchedEffect
            }
            val from = message.retiringFrom ?: TimeSource.Monotonic.markNow().also { message.retiringFrom = it }
            delay(noticeLifetimeMs.milliseconds - from.elapsedNow())
            queue.dismiss(message.id)
        }
    }

    Div(attrs = {
        classes("toast")
        onMouseEnter { onHold(true) }
        onMouseLeave { onHold(false) }
        onFocusIn { onHold(true) }
        onFocusOut { onHold(false) }
        // A failure is the only report the reader gets, so it interrupts; a notice waits
        // for a pause, said by the polite region it is added to.
        if (isNew && message.tone == ToastTone.Failure) attr("role", "alert")
    }) {
        Div(attrs = {
            classes("t-dot")
            if (message.tone == ToastTone.Failure) classes("t-bad")
        }) {}
        Span { Text(message.text) }
        message.action?.let { action ->
            Button(attrs = {
                classes("t-act")
                attr("type", "button")
                action.spokenLabel?.let { attr("aria-label", it) }
                onClick {
                    queue.dismiss(message.id)
                    action.onAction()
                }
            }) { Text(action.label) }
        }
        // A real button: this was a `<span role="button">` — announced as a button and then
        // impossible to press from the keyboard, with no tab stop and no key handler.
        Button(attrs = {
            classes("t-x")
            attr("type", "button")
            attr("aria-label", "Dismiss notification")
            onClick {
                queue.dismiss(message.id)
                message.action?.onDismiss()
            }
        }) {
            Icon(WebIcon.X, size = DISMISS_ICON_SIZE)
        }
    }
}

/**
 * The line a toast shows for [this] error.
 *
 * [AppError.message] is the user-facing text and is normally exactly right — it is a body-level
 * constant, written to be shown. [AuthError.RateLimited] is the one subtype where that constant
 * has to omit something the reader needs: "Try again later" cannot say *how much* later, because
 * the wait is per-instance and the constant is not. `retryAfterSeconds` carries it, and this is
 * where it gets said. The Android and desktop snackbar makes the identical exception for the
 * identical reason. A genuine server fault ([serverReference]) names its reference the same way on every platform,
 * so a screenshot leads straight to the server's log line.
 */
internal fun AppError.toastText(): String {
    val reference = serverReference
    return when {
        this is AuthError.RateLimited -> "Too many attempts. Try again in ${retryAfterSeconds}s."
        reference != null -> "Something went wrong on the server. Reference $reference."
        else -> message
    }
}

/**
 * How long a toast stays.
 *
 * Long enough to read a sentence twice, short enough not to sit over the page. Only notices use it;
 * every toast is also dismissible by hand — the timer is a convenience, not the only way out.
 */
private const val TOAST_LIFETIME_MS = 7_000L

/** How long a toast has to stand before moving it counts as moving one that was said. Said twice beats never said. */
private val SAID_AFTER = 500.milliseconds

/** How many toasts may stack before the oldest is retired. */
private const val MAX_VISIBLE = 3

private const val DISMISS_ICON_SIZE = 15
