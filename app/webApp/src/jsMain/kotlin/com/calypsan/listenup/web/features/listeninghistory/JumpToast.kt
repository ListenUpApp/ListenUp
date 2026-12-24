package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.web.design.DismissToast
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.design.ToastAction
import com.calypsan.listenup.web.design.ToastTone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Playing from Ch 13 · 0:00", with Undo: what follows each jump from the history once it plays. A jump that never
 * plays gets none: the player says why. One that can't be undone is only told, by a toast that leaves by itself.
 *
 * One for the whole app rather than one a page, because Undo still works after the page that made the jump has gone,
 * so the toast stays when the page does not. A newer jump takes the older toast down first: the queue folds a toast
 * into one that already says the same words, and that one's Undo would be the older jump's. It also goes once its Undo
 * can do nothing.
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

    fun offerUndo(jump: HistoryJump) {
        withdraw()
        waiting = scope.launch { if (jump.awaitPlaying()) say(jump) }
    }

    /** Takes the last jump's toast down, or keeps it from coming. */
    fun withdraw() {
        waiting?.cancel()
        dismiss()
    }

    private suspend fun say(jump: HistoryJump) {
        val text = HistoryWords.playingFrom(jump.place)
        if (!jump.canUndo()) return tell(text)
        dismiss =
            show(
                text = text,
                tone = ToastTone.Notice,
                action = ToastAction(HistoryWords.UNDO, onDismiss = jump.letGo, onAction = jump.undo),
            )
        jump.awaitSpent()
        dismiss()
    }
}
