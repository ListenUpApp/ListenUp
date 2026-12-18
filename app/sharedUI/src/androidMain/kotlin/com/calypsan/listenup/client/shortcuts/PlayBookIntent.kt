package com.calypsan.listenup.client.shortcuts

import android.content.Context
import android.content.Intent
import com.calypsan.listenup.client.MainActivity

/**
 * The intent that opens ListenUp and plays [bookId] ([ShortcutActions.PLAY_BOOK]): what a recent-book launcher
 * shortcut and an assistant's "open ListenUp to play it" both hand the system.
 */
internal fun playBookIntent(
    context: Context,
    bookId: String,
): Intent =
    Intent(context, MainActivity::class.java).apply {
        action = ShortcutActions.PLAY_BOOK
        putExtra(ShortcutActions.EXTRA_BOOK_ID, bookId)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
