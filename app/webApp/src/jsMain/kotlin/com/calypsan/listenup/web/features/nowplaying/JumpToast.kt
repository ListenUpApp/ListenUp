package com.calypsan.listenup.web.features.nowplaying

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.calypsan.listenup.client.playback.JumpUndo
import com.calypsan.listenup.web.design.DismissToast
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.design.ToastAction
import com.calypsan.listenup.web.design.ToastTone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Playback was sent to another place in a book, which [text] says; [awaitPlaying] waits until it plays from there, and
 * answers false when it never does. [undo] takes the jump back, even after the page that asked has closed; offer it
 * only if by then it [canUndo], and until [awaitSpent] answers. The listener closing the offer is [letGo].
 *
 * @property text null when no place was left behind: there is nothing to say or to take back.
 */
class UndoableJump(
    val text: String?,
    val awaitPlaying: suspend () -> Boolean,
    val canUndo: () -> Boolean,
    val awaitSpent: suspend () -> Unit,
    val letGo: () -> Unit,
    val undo: () -> Unit,
)

/** The jump this takes back, told as [text], or not at all. */
internal fun JumpUndo.toldAs(text: String?): UndoableJump =
    UndoableJump(
        text = text,
        awaitPlaying = { awaitPlaying() },
        canUndo = { canUndo() },
        awaitSpent = { awaitSpent() },
        letGo = { letGo() },
        undo = { undo() },
    )

/**
 * "Playing from Ch 13 · 0:00", with Undo: what follows each jump once it plays. A jump that never plays gets none: the
 * player says why. One that can't be undone is only told, by a toast that leaves by itself.
 *
 * One for the whole app rather than one a page, because Undo still works after the page that made the jump has gone,
 * so the toast stays when the page does not. A newer jump takes the older toast down first: the queue folds a toast
 * into one that already says the same words, and that one's Undo would be the older jump's. One that left no place behind takes it
 * down too: its Undo would go back to a place from before this one. It also goes once its Undo can do nothing.
 *
 * @property scope waits for a jump to play. It has to outlive the page, as the toast does.
 */
internal class JumpToast(
    private val scope: CoroutineScope,
    private val show: ShowActionToast,
    private val tell: (String) -> Unit,
) {
    private var dismiss: DismissToast = {}
    private var waiting: Job? = null

    fun offerUndo(jump: UndoableJump) {
        withdraw()
        val text = jump.text ?: return jump.letGo()
        waiting = scope.launch { if (jump.awaitPlaying()) say(jump, text) }
    }

    /** Takes the last jump's toast down, or keeps it from coming. */
    fun withdraw() {
        waiting?.cancel()
        dismiss()
    }

    private suspend fun say(
        jump: UndoableJump,
        text: String,
    ) {
        if (!jump.canUndo()) return tell(text)
        dismiss =
            show(
                text = text,
                tone = ToastTone.Notice,
                action = ToastAction("Undo", onDismiss = jump.letGo, onAction = jump.undo),
            )
        jump.awaitSpent()
        dismiss()
    }
}

/** The shell's one [JumpToast]. */
@Composable
internal fun rememberJumpToast(
    onActionToast: ShowActionToast,
    onToast: (String) -> Unit,
): JumpToast {
    val showToast by rememberUpdatedState(onActionToast)
    val tell by rememberUpdatedState(onToast)
    val scope = rememberCoroutineScope()
    val toast = remember { JumpToast(scope, { text, tone, action -> showToast(text, tone, action) }) { tell(it) } }
    // Toasts outlive the shell, which signing out takes down: nobody else gets to undo this reader's jump.
    DisposableEffect(toast) { onDispose { toast.withdraw() } }
    return toast
}
