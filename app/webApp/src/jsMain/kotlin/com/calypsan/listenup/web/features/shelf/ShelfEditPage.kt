package com.calypsan.listenup.web.features.shelf

import com.calypsan.listenup.web.nav.rememberUnsavedWorkGuard
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.shelf.CreateEditShelfUiState
import com.calypsan.listenup.web.design.CheckboxField
import com.calypsan.listenup.web.design.ConfirmDialog
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.design.TextAreaField
import org.jetbrains.compose.web.attributes.onSubmit
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Form
import org.jetbrains.compose.web.dom.Text
import com.calypsan.listenup.web.design.SkeletonRegion

/**
 * Create a shelf, or change one that exists.
 *
 * One page for both, because they differ only in what fills the fields first and whether Delete is
 * offered — and a second page would be the same form with a different heading, kept in sync by hand.
 *
 * The text lives here rather than in [CreateEditShelfUiState], exactly as the Compose screen keeps
 * it in `rememberSaveable`: a ViewModel that owned every keystroke would re-emit the whole state on
 * each one, and the shared VM deliberately does not.
 *
 * Cancel asks "discard changes?" while the fields differ from what the form opened on, using the
 * shared ViewModel's own answer ([hasChanges]).
 *
 * Deleting asks through the shared [ConfirmDialog]. It shipped as a two-step inline confirm because
 * web had no dialog primitive and inventing one inside a feature would have committed the design
 * system to an unreviewed pattern; "sign out all other devices" was the second destructive action, which is
 * where that pattern got decided. Two shapes of "are you sure" in one app was the thing to avoid.
 *
 * [CreateEditShelfUiState.Loaded] seeds the inputs once, by keying their `remember` on the last one
 * seen. Re-seeding on every emission would overwrite whatever the person had typed the moment anything else
 * re-rendered; an effect would seed a frame late, which is a blank form on first paint.
 */
@Composable
fun ShelfEditPage(
    state: CreateEditShelfUiState,
    isEditing: Boolean,
    onSave: (name: String, description: String, isPrivate: Boolean) -> Unit,
    onDelete: () -> Unit,
    onDismissError: () -> Unit,
    onCancel: () -> Unit,
    hasChanges: (name: String, description: String, isPrivate: Boolean) -> Boolean,
) {
    val opened = rememberOpenedShelf(state)
    // Keyed on the opened shelf, so the fields carry it from their very first composition rather
    // than a frame later — and so a re-emission of the SAME shelf (a data class, so an equal key)
    // leaves whatever has been typed alone. Only a genuinely different shelf re-seeds.
    val draft = remember(opened) { ShelfDraft(opened) }
    var confirmingDelete by remember { mutableStateOf(false) }

    val saving = state is CreateEditShelfUiState.Saving
    val cannotOpen = isEditing && opened == null && state is CreateEditShelfUiState.Error
    if (!cannotOpen) ClearRefusal(state, onDismissError)
    val guard =
        rememberUnsavedWorkGuard(
            dirty =
                holdsDraft(
                    isEditing,
                    isLoaded = opened != null,
                    changed = hasChanges(draft.name, draft.description, draft.isPrivate),
                ),
        )
    guard.Dialog()
    val heading = if (isEditing) "Edit shelf" else "New shelf"

    Div(attrs = { classes("shelf-edit") }) {
        PageHeader(title = heading)

        if (state is CreateEditShelfUiState.LoadingExisting) {
            SkeletonRegion { Div(attrs = { classes("skel", "shelf-skel") }) }
            return@Div
        }

        if (cannotOpen) {
            CannotOpen(onCancel)
            return@Div
        }

        ShelfForm(draft, saving, onSave, onCancel = { guard.leave(onCancel) })

        if (isEditing) {
            DeleteShelfSection(
                saving = saving,
                confirming = confirmingDelete,
                onAsk = { confirmingDelete = true },
                onDismiss = { confirmingDelete = false },
                onDelete = onDelete,
            )
        }
    }
}

/** What the form holds now, starting from the shelf it [opened] on, or from nothing. */
private class ShelfDraft(
    opened: CreateEditShelfUiState.Loaded?,
) {
    var name by mutableStateOf(opened?.name.orEmpty())
    var description by mutableStateOf(opened?.description.orEmpty())
    var isPrivate by mutableStateOf(opened?.isPrivate ?: false)
}

@Composable
private fun ShelfForm(
    draft: ShelfDraft,
    saving: Boolean,
    onSave: (name: String, description: String, isPrivate: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    // A real <form>, so Enter submits and the browser's own field semantics apply — the same
    // reason the auth screens are forms rather than divs full of inputs.
    val submit = onSave
    Form(attrs = {
        classes("shelf-form")
        this.onSubmit { event ->
            event.preventDefault()
            if (draft.name.isNotBlank() && !saving) {
                submit(draft.name.trim(), draft.description.trim(), draft.isPrivate)
            }
        }
    }) {
        Field(
            label = "Name",
            value = draft.name,
            onInput = { draft.name = it },
            placeholder = "Comfort reads",
        )
        TextAreaField(
            label = "Description",
            value = draft.description,
            onInput = { draft.description = it },
            placeholder = "What is this shelf for?",
        )
        CheckboxField(
            label = "Private — only you can see this shelf",
            checked = draft.isPrivate,
            onChange = { draft.isPrivate = it },
        )

        Div(attrs = { classes("shelf-form-actions") }) {
            Button(
                kind = ButtonKind.Primary,
                submit = true,
                attrs = {
                    // Disabled on an empty name rather than validated after the fact: a shelf with
                    // no name is the one input this form genuinely cannot accept.
                    if (draft.name.isBlank() || saving) attr("disabled", "")
                },
            ) { Text(if (saving) "Saving…" else "Save") }

            Button(kind = ButtonKind.Secondary, onClick = { onCancel() }) { Text("Cancel") }
        }
    }
}

/** The app's own error message has already said a refused save or delete: it is done with, and the form stays as typed. */
@Composable
private fun ClearRefusal(
    state: CreateEditShelfUiState,
    onDismissError: () -> Unit,
) {
    LaunchedEffect(state) { if (state is CreateEditShelfUiState.Error) onDismissError() }
}

/** A shelf that never loaded leaves nothing to edit: the way back, not an empty form. The app's error message says why. */
@Composable
private fun CannotOpen(onBack: () -> Unit) {
    EmptyState(title = "This shelf could not be opened") {
        Button(kind = ButtonKind.Primary, onClick = onBack) { Text("Back") }
    }
}

/**
 * Deleting a shelf: a quiet way in, and the shared dialog for the actual question.
 *
 * Its own composable because inlining it pushed [ShelfEditPage] past its cognitive-complexity
 * limit — which was a fair complaint, not a metric to route around: the form and the destructive
 * action beside it are two different things to reason about.
 *
 * Set apart from the form above it, because deleting is not one of the form's actions. Putting it
 * in the same row as Save is how someone deletes a shelf they meant to rename.
 */
@Composable
private fun DeleteShelfSection(
    saving: Boolean,
    confirming: Boolean,
    onAsk: () -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    Div(attrs = { classes("shelf-danger") }) {
        Button(
            kind = ButtonKind.Secondary,
            onClick = { onAsk() },
            enabled = !saving,
        ) { Text("Delete shelf") }
    }

    ConfirmDialog(
        open = confirming,
        title = "Delete this shelf?",
        // Answers the question someone deleting a grouping actually has.
        body = "The shelf is removed for everyone it was shared with. The books stay in your library.",
        confirmLabel = "Delete shelf",
        onConfirm = {
            onDismiss()
            onDelete()
        },
        onDismiss = onDismiss,
    )
}

/**
 * The shelf the form opened on, kept past `Loaded`.
 *
 * Save moves the state on to `Saving`, and a refusal on to `Error` and `Idle`. Keying the fields on
 * the live state re-seeded them to empty there — pressing Save blanked the form, and a refused save
 * left it blank. Only a genuinely different `Loaded` replaces the one held.
 */
@Composable
private fun rememberOpenedShelf(state: CreateEditShelfUiState): CreateEditShelfUiState.Loaded? {
    var opened by remember { mutableStateOf<CreateEditShelfUiState.Loaded?>(null) }
    val loaded = state as? CreateEditShelfUiState.Loaded
    if (loaded != null && loaded != opened) opened = loaded
    return opened
}

/** Edit mode has nothing to lose until the shelf has loaded into the fields; create mode always does. */
private fun holdsDraft(
    isEditing: Boolean,
    isLoaded: Boolean,
    changed: Boolean,
): Boolean = (!isEditing || isLoaded) && changed
