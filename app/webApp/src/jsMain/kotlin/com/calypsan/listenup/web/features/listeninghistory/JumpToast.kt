package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.web.design.DismissToast
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.design.ToastAction
import com.calypsan.listenup.web.design.ToastTone

/**
 * "Playing from Ch 13 · 0:00", with Undo: what follows each jump from the history.
 *
 * One for the whole app rather than one a page, because Undo still works after the page that made the jump has gone,
 * so the toast stays when the page does not. A newer jump takes the older toast down first: the queue folds a toast
 * into one that already says the same words, and that one's Undo would be the older jump's.
 */
internal class JumpToast(
    private val show: ShowActionToast,
) {
    private var dismiss: DismissToast = {}

    fun offerUndo(jump: HistoryJump) {
        dismiss()
        dismiss =
            show(
                text = HistoryWords.playingFrom(jump.place),
                tone = ToastTone.Notice,
                action = ToastAction(HistoryWords.UNDO, jump.undo),
            )
    }
}
