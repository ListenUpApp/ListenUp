package com.calypsan.listenup.web.features.bookdetail

import com.calypsan.listenup.client.presentation.bookdetail.byteSizeLabel
import androidx.compose.runtime.Composable
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.client.domain.model.BookDocument
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.web.design.ConfirmDialog

/**
 * Confirmation for **deleting a book from the server** — its folder and everything in it.
 *
 * The body names the files ListenUp tracks there (audio plus documents) and what they weigh, then says out loud that
 * everything else in its folder goes too, for every member, with no undo. No folder path: the client does not know the
 * book's folder (only its library root, which is NOT deleted), so naming one would be wrong in the worst place.
 *
 * **Delete book** wears the danger colour and waits for "I understand the folder is deleted too" to be ticked, every
 * time the dialog opens: one click is not enough for a delete that reaches every device.
 *
 * ⛔ It stays open while the delete runs, and when the server refuses with [BookError.FolderNotExclusive]: only this
 * dialog says that one, naming the book that blocked the delete — "another book shares this folder" without saying
 * which leaves the admin nothing to act on. For any other refusal the page closes it, and the app's own error message
 * says why. Success never returns here: `BookDeleted` takes the reader off the page.
 */
@Composable
internal fun DeleteBookDialog(
    ready: BookDetailUiState.Ready,
    documents: List<BookDocument>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val trackedFiles = ready.book.audioFiles.size + documents.size
    val trackedBytes = ready.book.audioFiles.sumOf { it.size } + documents.sumOf { it.size }
    val files = if (trackedFiles == 1) "1 file" else "$trackedFiles files"
    ConfirmDialog(
        open = true,
        title = "Delete “${ready.book.title}” from the server?",
        // The natives' words (`book_detail_delete_server_body`), character for character.
        body =
            "This deletes $files (${byteSizeLabel(trackedBytes)}) and everything else in its folder from your " +
                "server. Every member loses it, and downloads are removed from their devices. This can’t be undone.",
        confirmLabel = "Delete book",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        error = (ready.deleteError as? BookError.FolderNotExclusive)?.let(::blockedBy),
        busy = ready.isDeletingBook,
        acknowledgement = "I understand the folder is deleted too",
        destructive = true,
    )
}

private fun blockedBy(refusal: BookError.FolderNotExclusive): String =
    "“${refusal.otherBookTitle}” is in the same folder, so deleting this book would take it too. Nothing was deleted."
