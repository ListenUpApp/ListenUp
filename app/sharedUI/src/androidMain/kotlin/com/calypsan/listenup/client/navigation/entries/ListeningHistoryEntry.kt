package com.calypsan.listenup.client.navigation.entries

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.features.listeninghistory.ListeningHistoryScreen
import com.calypsan.listenup.client.navigation.ListeningHistory
import com.calypsan.listenup.client.navigation.popFrom
import kotlinx.coroutines.CoroutineScope

/**
 * The listening history entry: every book's, or one book's.
 *
 * [scope] belongs to the shell, not to this entry. The snackbar that takes a jump back is still there after the
 * listener has left the screen that jumped.
 */
internal fun EntryProviderScope<NavKey>.listeningHistoryEntry(
    backStack: NavBackStack<NavKey>,
    scope: CoroutineScope,
    onOpenLibrary: () -> Unit,
) {
    entry<ListeningHistory> { args ->
        ListeningHistoryScreen(
            bookId = args.bookId,
            openAt = args.openAt,
            onBack = {
                backStack.popFrom(args)
            },
            onOpenBookHistory = { bookId ->
                backStack.add(ListeningHistory(bookId = bookId))
            },
            onGoToLibrary = onOpenLibrary,
            messageScope = scope,
        )
    }
}
