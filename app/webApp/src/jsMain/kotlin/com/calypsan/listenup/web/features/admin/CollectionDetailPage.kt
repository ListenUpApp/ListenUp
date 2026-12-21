package com.calypsan.listenup.web.features.admin

import com.calypsan.listenup.web.nav.rememberUnsavedWorkGuard
import com.calypsan.listenup.web.design.RestrictedMarker
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Breadcrumb
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import com.calypsan.listenup.client.domain.model.CollectionBookItem
import com.calypsan.listenup.client.presentation.admin.AdminCollectionDetailUiState
import com.calypsan.listenup.client.presentation.admin.CollectionShareItem
import com.calypsan.listenup.web.design.EmptyLook
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.DialogActions
import com.calypsan.listenup.web.design.DialogText
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.FormSection
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.coverUrl
import com.calypsan.listenup.web.design.disabledWhen
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * One collection: its name, the books in it, and the people who can see it.
 *
 * Pure in [state]; the store wiring lives one level up. Both panels the page can open — the book
 * search and the member picker — are ViewModel state rather than view-local, because each one loads
 * something when it opens and the ViewModel is what does the loading.
 *
 * ⛔ **A system collection is read-only here.** The library's inbox and its all-books collection are
 * the server's, and it refuses to rename them or change what is in them. The name field is disabled
 * and says why, and Add books is absent — the same three guards Compose applies. Offering controls
 * that the server will reject is worse than not offering them: the reader learns the app lies.
 */
@Composable
fun CollectionDetailPage(
    state: AdminCollectionDetailUiState,
    onNameChange: (String) -> Unit,
    onSaveName: () -> Unit,
    onRemoveBook: (String) -> Unit,
    onOpenAddBooks: () -> Unit,
    onCloseAddBooks: () -> Unit,
    onBookQuery: (String) -> Unit,
    onAddBook: (String) -> Unit,
    onShowAddMember: () -> Unit,
    onHideAddMember: () -> Unit,
    onShare: (String) -> Unit,
    onRevokeShare: (String) -> Unit,
    onClearError: () -> Unit,
    onRetry: () -> Unit,
    onOpenCollections: () -> Unit,
    /**
     * A rename landed. The host says so and clears the ViewModel's flag — once per save, because
     * the effect below keys on the flag and clearing it is what re-arms it.
     */
    onSaveConfirmed: () -> Unit,
) {
    val saved = (state as? AdminCollectionDetailUiState.Ready)?.saveSuccess == true
    LaunchedEffect(saved) { if (saved) onSaveConfirmed() }
    val name = (state as? AdminCollectionDetailUiState.Ready)?.collection?.name ?: "Collection"
    // A managed collection's name is fixed, so there is no draft to lose on it.
    val renameDraft =
        (state as? AdminCollectionDetailUiState.Ready)?.let { it.isDirty && !it.collection.isSystem } == true
    val guard = rememberUnsavedWorkGuard(dirty = renameDraft)
    guard.Dialog()
    Div(attrs = { classes("cdet") }) {
        Breadcrumb(trail = ["Collections", name], onNavigate = { guard.leave(onOpenCollections) })

        PageHeader(
            title = name,
            pending = state is AdminCollectionDetailUiState.Loading,
        )

        when (state) {
            AdminCollectionDetailUiState.Loading -> {
                Div(attrs = { classes("skel", "cdet-skel") })
            }

            is AdminCollectionDetailUiState.Error -> {
                EmptyState(title = "This collection can't be shown", body = state.message) {
                    Button(kind = ButtonKind.Primary, onClick = { onRetry() }) { Text("Try again") }
                }
            }

            is AdminCollectionDetailUiState.Ready -> {
                ReadyContent(
                    state = state,
                    onNameChange = onNameChange,
                    onSaveName = onSaveName,
                    onRemoveBook = onRemoveBook,
                    onOpenAddBooks = onOpenAddBooks,
                    onCloseAddBooks = onCloseAddBooks,
                    onBookQuery = onBookQuery,
                    onAddBook = onAddBook,
                    onShowAddMember = onShowAddMember,
                    onHideAddMember = onHideAddMember,
                    onShare = onShare,
                    onRevokeShare = onRevokeShare,
                    onClearError = onClearError,
                )
            }
        }
    }
}

@Suppress("LongMethod")
@Composable
private fun ReadyContent(
    state: AdminCollectionDetailUiState.Ready,
    onNameChange: (String) -> Unit,
    onSaveName: () -> Unit,
    onRemoveBook: (String) -> Unit,
    onOpenAddBooks: () -> Unit,
    onCloseAddBooks: () -> Unit,
    onBookQuery: (String) -> Unit,
    onAddBook: (String) -> Unit,
    onShowAddMember: () -> Unit,
    onHideAddMember: () -> Unit,
    onShare: (String) -> Unit,
    onRevokeShare: (String) -> Unit,
    onClearError: () -> Unit,
) {
    val managed = state.collection.isSystem

    // An older failure still on the page would read as this load's, so it goes before the people are asked for.
    val loadPeople = {
        onClearError()
        onShowAddMember()
    }

    state.error?.let { message -> CollectionNotice(message, onClearError) }

    FormSection(title = "Name") {
        Field(
            label = "Collection name",
            value = state.editedName,
            onInput = onNameChange,
            id = "cdet-name",
            enabled = !managed,
        )
        P(attrs = { classes("cdet-hint") }) {
            Text(
                if (managed) {
                    "The server manages this collection, so its name is fixed."
                } else {
                    "What this collection is called, everywhere it appears."
                },
            )
        }
        // Absent rather than disabled while there is nothing to save: a Save button that is
        // permanently greyed on a screen you did not come here to edit is just furniture.
        if (state.isDirty && !managed) {
            Div(attrs = { classes("edit-actions") }) {
                Button(
                    kind = ButtonKind.Primary,
                    onClick = { onSaveName() },
                    enabled = !state.isSaving,
                ) { Text(if (state.isSaving) "Saving…" else "Save changes") }
            }
        }
    }

    FormSection(title = "Books") {
        if (!managed) {
            Div(attrs = { classes("cdet-sec-act") }) {
                Button(
                    kind = ButtonKind.Secondary,
                    size = ButtonSize.Sm,
                    onClick = { onOpenAddBooks() },
                    attrs = {
                        classes("cdet-add")
                    },
                ) { Text("Add books") }
            }
        }
        if (state.books.isEmpty()) {
            Nothing("Nothing in this collection yet.")
        } else {
            Div(attrs = { classes("cdet-books") }) {
                state.books.forEach { book ->
                    key(book.id) {
                        BookRow(
                            book = book,
                            isRemoving = state.removingBookId == book.id,
                            canRemove = !managed,
                            onRemove = { onRemoveBook(book.id) },
                        )
                    }
                }
            }
        }
    }

    FormSection(title = "Shared with") {
        Div(attrs = { classes("cdet-sec-act") }) {
            Button(
                kind = ButtonKind.Secondary,
                size = ButtonSize.Sm,
                onClick = loadPeople,
                attrs = {
                    classes("cdet-share")
                    disabledWhen(state.isSharing)
                },
            ) { Text("Share with someone") }
        }
        if (state.shares.isEmpty()) {
            // Not "nobody can see this": the owner always can, and the all-books collection is
            // visible to everyone without a share row. Saying only what is true.
            Nothing("Not shared with anyone yet.")
        } else {
            Div(attrs = { classes("cdet-shares") }) {
                state.shares.forEach { share ->
                    key(share.userId) {
                        ShareRow(
                            share = share,
                            isRemoving = state.removingShareUserId == share.userId,
                            onRevoke = { onRevokeShare(share.userId) },
                        )
                    }
                }
            }
        }
    }

    if (state.showAddBooks) {
        AddBooksDialog(
            state = state,
            onQuery = onBookQuery,
            onAdd = onAddBook,
            onDismiss = onCloseAddBooks,
        )
    }

    if (state.showAddMemberSheet) {
        AddMemberDialog(
            state = state,
            onRetry = loadPeople,
            onShare = onShare,
            onDismiss = onHideAddMember,
        )
    }
}

@Composable
private fun BookRow(
    book: CollectionBookItem,
    isRemoving: Boolean,
    canRemove: Boolean,
    onRemove: () -> Unit,
) {
    Div(attrs = { classes("cdet-book") }) {
        Cover(
            title = book.title,
            imageUrl = coverUrl(book.id, book.coverHash, width = COVER_RUNG),
            size = COVER_SIZE,
            radius = COVER_RADIUS,
            decorative = true,
            overlay = { RestrictedMarker(book.id, compact = true) },
        )
        Div(attrs = { classes("cdet-book-t") }) {
            Span(attrs = { classes("cdet-book-title") }) { Text(book.title) }
            book.author?.takeIf { it.isNotBlank() }?.let { author ->
                Span(attrs = { classes("cdet-book-by") }) { Text(author) }
            }
        }
        if (canRemove) {
            Button(
                kind = ButtonKind.Icon,
                size = ButtonSize.Sm,
                onClick = { onRemove() },
                label = "Remove ${book.title} from this collection",
                attrs = {
                    classes("cdet-x")
                    disabledWhen(isRemoving)
                    attr("title", "Remove from this collection")
                },
            ) { Icon(WebIcon.X, size = SMALL_ICON) }
        }
    }
}

@Composable
private fun ShareRow(
    share: CollectionShareItem,
    isRemoving: Boolean,
    onRevoke: () -> Unit,
) {
    Div(attrs = { classes("cdet-share-row") }) {
        Span(attrs = { classes("cdet-share-n") }) { Text(share.displayName) }
        Span(attrs = { classes("cdet-share-p") }) { Text(share.permission.lowercase()) }
        Button(
            kind = ButtonKind.Icon,
            size = ButtonSize.Sm,
            onClick = { onRevoke() },
            label = "Stop sharing with ${share.displayName}",
            attrs = {
                classes("cdet-x")
                disabledWhen(isRemoving)
                attr("title", "Stop sharing")
            },
        ) { Icon(WebIcon.X, size = SMALL_ICON) }
    }
}

/**
 * Search the library and add what you find.
 *
 * Typing is the only trigger: the ViewModel debounces and searches, so there is no Search button to
 * press and nothing here decides when a query is worth running.
 */
@Composable
private fun AddBooksDialog(
    state: AdminCollectionDetailUiState.Ready,
    onQuery: (String) -> Unit,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalDialog(open = true, title = "Add books", onDismiss = onDismiss) {
        Field(
            label = "Search the library",
            value = state.bookQuery,
            onInput = onQuery,
            id = "cdet-book-query",
        )
        Div(attrs = { classes("cdet-results") }) {
            when {
                state.isSearchingBooks -> {
                    Nothing("Searching…")
                }

                // Two different nothings: nothing typed yet, and nothing found. A reader who has
                // typed a title needs to know the search ran and came back empty.
                state.bookQuery.isBlank() -> {
                    Nothing("Type a title or an author.")
                }

                state.bookSearchFailed -> {
                    LoadFailed("The search didn't finish.", onRetry = { onQuery(state.bookQuery) })
                }

                state.bookResults.isEmpty() -> {
                    Nothing("Nothing matched \"${state.bookQuery}\".")
                }

                else -> {
                    state.bookResults.forEach { hit ->
                        key(hit.id) {
                            Button(attrs = {
                                classes("cdet-result")
                                attr("type", VALUE_BUTTON)
                                onClick { onAdd(hit.id) }
                            }) {
                                Span(attrs = { classes("cdet-result-t") }) { Text(hit.name) }
                                Icon(WebIcon.Plus, size = SMALL_ICON)
                            }
                        }
                    }
                }
            }
        }
        Div(attrs = { classes("dlg-actions") }) {
            // No confirm: each result adds on click, and the dialog stays open so several books
            // can go in without reopening it. Done is the only way out, so it is the only button.
            Button(kind = ButtonKind.Primary, onClick = { onDismiss() }) { Text("Done") }
        }
    }
}

/** Who else can see this collection. Anyone already shared with is not offered twice. */
@Composable
private fun AddMemberDialog(
    state: AdminCollectionDetailUiState.Ready,
    onRetry: () -> Unit,
    onShare: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val alreadyShared = state.shares.map { it.userId }.toSet()
    val offerable = state.availableUsers.filterNot { it.id in alreadyShared }

    ModalDialog(open = true, title = "Share with someone", onDismiss = onDismiss) {
        when {
            state.isLoadingUsers -> {
                DialogText("Loading people…")
            }

            state.availableUsers.isEmpty() && state.error != null -> {
                LoadFailed("The list of people didn't load.", onRetry)
            }

            offerable.isEmpty() -> {
                DialogText(
                    // The people offered leave out those who already have it, so none left can mean either.
                    if (state.availableUsers.isEmpty() && state.shares.isEmpty()) {
                        "There is nobody else on this server yet."
                    } else {
                        "Everyone on this server already has this collection."
                    },
                )
            }

            else -> {
                Div(attrs = { classes("cdet-people") }) {
                    offerable.forEach { user ->
                        key(user.id) {
                            Button(attrs = {
                                classes("cdet-person")
                                attr("type", VALUE_BUTTON)
                                onClick { onShare(user.id) }
                            }) {
                                Span(attrs = { classes("cdet-person-n") }) { Text(user.displayName ?: user.email) }
                                Icon(WebIcon.Plus, size = SMALL_ICON)
                            }
                        }
                    }
                }
            }
        }
        DialogActions(confirmLabel = "Done", onConfirm = onDismiss, onDismiss = onDismiss)
    }
}

/**
 * What an open dialog shows in place of a list it couldn't get: which one, and the way to ask again. The reason is
 * the toast's to give, inside this same dialog.
 */
@Composable
private fun LoadFailed(
    text: String,
    onRetry: () -> Unit,
) {
    DialogText(text)
    Button(
        kind = ButtonKind.Secondary,
        size = ButtonSize.Sm,
        onClick = onRetry,
        attrs = { classes("cdet-retry") },
    ) { Text("Try again") }
}

/** A line saying there is nothing here — which of the several nothings is the caller's to say. */
@Composable
private fun Nothing(text: String) {
    EmptyState(title = text, look = EmptyLook.Inline)
}

private const val VALUE_BUTTON = "button"

private const val SMALL_ICON = 16

private const val COVER_SIZE = 48

/** 2× the rendered width, so the derivative the server picks stays sharp on dense displays. */
private const val COVER_RUNG = 96

private const val COVER_RADIUS = 6
