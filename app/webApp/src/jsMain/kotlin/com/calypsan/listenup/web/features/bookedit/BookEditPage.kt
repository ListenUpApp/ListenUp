package com.calypsan.listenup.web.features.bookedit

import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.LoadingState
import com.calypsan.listenup.web.design.PageHeader
import kotlin.js.Date
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.domain.model.Language
import com.calypsan.listenup.client.presentation.bookedit.BookEditUiEvent
import com.calypsan.listenup.client.presentation.bookedit.BookEditForm
import com.calypsan.listenup.client.presentation.bookedit.BookEditUiState
import com.calypsan.listenup.web.features.edit.EditInlineError
import com.calypsan.listenup.web.features.edit.EditLoadFailed
import com.calypsan.listenup.web.design.Breadcrumb
import com.calypsan.listenup.web.features.narration.AiNarrationWords
import com.calypsan.listenup.web.nav.rememberUnsavedWorkGuard
import com.calypsan.listenup.web.design.CheckboxField
import com.calypsan.listenup.web.design.DateField
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.FormSection
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.RelationField
import com.calypsan.listenup.web.design.SelectField
import com.calypsan.listenup.web.design.SelectOption
import com.calypsan.listenup.web.design.TextAreaField
import com.calypsan.listenup.api.dto.ContributorRole
import com.calypsan.listenup.client.presentation.bookedit.displayName
import com.calypsan.listenup.web.design.RelationChip
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.attributes.onSubmit
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Form
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text

/**
 * Book Edit — the core metadata of one book, over the shared
 * [com.calypsan.listenup.client.presentation.bookedit.BookEditViewModel]'s state.
 *
 * Pure in [state], exactly as Book Detail is: every value rendered here comes from the ViewModel
 * and every change leaves as a [BookEditUiEvent]. Nothing is fetched or held at this layer, which
 * is what lets a spec drive any state — mid-save, errored, half-filled — deterministically.
 *
 * **Scope is deliberately the plain fields.** Contributors, series, genres and tags are edited
 * through search-and-pick affordances that each need a real picker; the ViewModel already carries
 * their state and events, so they arrive as additions here rather than as a rewrite. Leaving them
 * out is not the same as dropping them: an unedited field keeps whatever the book already had,
 * because Save sends the ViewModel's whole state, not this form's subset.
 *
 * Cancel, the breadcrumb, the sidebar and the browser's Back all ask before discarding a draft, as
 * both native clients do.
 */
@Composable
fun BookEditPage(
    state: BookEditUiState,
    onEvent: (BookEditUiEvent) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenBook: () -> Unit,
) {
    val editing = state as? BookEditUiState.Editing
    val guard = rememberUnsavedWorkGuard(dirty = editing?.hasChanges == true)
    guard.Dialog()
    val title = editing?.form?.title.orEmpty()
    Div(attrs = { classes("bd") }) {
        Breadcrumb(["Library", title.ifBlank { "Book" }, "Edit"]) { index ->
            guard.leave { if (index == 0) onOpenLibrary() else onOpenBook() }
        }
        PageHeader(
            title = title.ifBlank { "Book" },
            documentTitle = "Edit " + title.ifBlank { "book" },
            pending = state is BookEditUiState.Loading,
        )

        when (state) {
            BookEditUiState.Loading -> {
                LoadingState()
            }

            is BookEditUiState.LoadFailed -> {
                EditLoadFailed(
                    error = state.error,
                    onBack = onOpenBook,
                    onRetry = { onEvent(BookEditUiEvent.RetryLoad) },
                )
            }

            is BookEditUiState.Editing -> {
                EditingBody(state, onEvent, onCancel = { guard.leave { onEvent(BookEditUiEvent.Cancel) } })
            }
        }
    }
}

@Composable
private fun EditingBody(
    editing: BookEditUiState.Editing,
    onEvent: (BookEditUiEvent) -> Unit,
    onCancel: () -> Unit,
) {
    val state = editing.form
    editing.inlineError?.let { error ->
        EditInlineError(error = error, onDismiss = { onEvent(BookEditUiEvent.DismissError) })
    }

    // A real <form> spanning the sections AND the actions, so Enter in any field saves — the
    // browser's implicit submission needs the submit button inside the same form as the
    // fields. preventDefault stops the navigation that would otherwise reload the page and
    // discard every unsaved edit on it.
    Form(attrs = {
        classes("edit-body")
        onSubmit { event ->
            event.preventDefault()
            onEvent(BookEditUiEvent.Save)
        }
    }) {
        FormSection("Cover") { CoverField(state, isUploading = editing.isUploadingCover, onEvent = onEvent) }
        FormSection("Details") { CoreFields(state, onEvent) }
        FormSection("People") { ContributorFields(state, onEvent) }
        FormSection("Series") { SeriesFields(state, onEvent) }
        FormSection("Classification") { ClassificationFields(state, onEvent) }
        FormSection("Identifiers") { IdentifierFields(state, onEvent) }
        FormSection("Library") { LibraryFields(state, onEvent) }
        EditActions(isSaving = editing.isSaving, onCancel = onCancel)
    }
}

/** Title through publisher — what a reader actually corrects on an imported book. */
@Composable
private fun CoreFields(
    state: BookEditForm,
    onEvent: (BookEditUiEvent) -> Unit,
) {
    Div(attrs = { classes("edit-grid") }) {
        Field(
            label = "Title",
            value = state.title,
            onInput = { onEvent(BookEditUiEvent.TitleChanged(it)) },
            id = "edit-title",
        )
        Field(
            label = "Sort title",
            value = state.sortTitle,
            onInput = { onEvent(BookEditUiEvent.SortTitleChanged(it)) },
            placeholder = "Ignored leading articles, e.g. \"Martian, The\"",
            id = "edit-sort-title",
        )
    }
    Field(
        label = "Subtitle",
        value = state.subtitle,
        onInput = { onEvent(BookEditUiEvent.SubtitleChanged(it)) },
        id = "edit-subtitle",
    )
    TextAreaField(
        label = "Description",
        value = state.description,
        onInput = { onEvent(BookEditUiEvent.DescriptionChanged(it)) },
        id = "edit-description",
    )
    Div(attrs = { classes("edit-grid") }) {
        Field(
            label = "Publisher",
            value = state.publisher,
            onInput = { onEvent(BookEditUiEvent.PublisherChanged(it)) },
            id = "edit-publisher",
        )
        Field(
            label = "Publish year",
            value = state.publishYear,
            onInput = { onEvent(BookEditUiEvent.PublishYearChanged(it)) },
            id = "edit-publish-year",
        )
    }
    SelectField(
        label = "Language",
        value = state.language,
        options = LANGUAGE_OPTIONS,
        onSelect = { onEvent(BookEditUiEvent.LanguageChanged(it)) },
        emptyLabel = "Not recorded",
        id = "edit-language",
    )
}

/**
 * Genres, tags, moods and collections — four relations, one control.
 *
 * Genres and collections pass no `onCreate`: a genre is system-controlled and a collection is
 * curated, so both may only be chosen. Tags and moods may be invented, and [RelationField] makes
 * that an explicit button rather than something Enter does by accident.
 *
 * Collections render only for an admin, because [BookEditForm.isAdmin] is the ViewModel's word
 * on whether this reader may attach one — offering the control to everyone else would be a form
 * field whose save is refused.
 */
@Composable
private fun ClassificationFields(
    state: BookEditForm,
    onEvent: (BookEditUiEvent) -> Unit,
) {
    RelationField(
        label = "Genres",
        attached = state.genres.map { it.toChip() },
        query = state.genreSearchQuery,
        results = state.genreSearchResults.map { it.toChip() },
        onQueryChange = { onEvent(BookEditUiEvent.GenreSearchQueryChanged(it)) },
        onSelect = { chip ->
            state.genreSearchResults.firstOrNull { it.id == chip.id }?.let {
                onEvent(
                    BookEditUiEvent.GenreSelected(it),
                )
            }
        },
        onRemove = { chip ->
            state.genres.firstOrNull { it.id == chip.id }?.let { onEvent(BookEditUiEvent.RemoveGenre(it)) }
        },
        placeholder = "Search genres…",
        id = "edit-genres",
    )
    RelationField(
        label = "Tags",
        attached = state.tags.map { it.toChip() },
        query = state.tagSearchQuery,
        results = state.tagSearchResults.map { it.toChip() },
        loading = state.tagSearchLoading,
        onQueryChange = { onEvent(BookEditUiEvent.TagSearchQueryChanged(it)) },
        onSelect = { chip ->
            state.tagSearchResults.firstOrNull { it.id == chip.id }?.let { onEvent(BookEditUiEvent.TagSelected(it)) }
        },
        onRemove = { chip ->
            state.tags.firstOrNull { it.id == chip.id }?.let { onEvent(BookEditUiEvent.RemoveTag(it)) }
        },
        onCreate = { name -> onEvent(BookEditUiEvent.TagEntered(name)) },
        placeholder = "Search tags…",
        id = "edit-tags",
    )
    RelationField(
        label = "Moods",
        attached = state.moods.map { it.toChip() },
        query = state.moodSearchQuery,
        results = state.moodSearchResults.map { it.toChip() },
        loading = state.moodSearchLoading,
        onQueryChange = { onEvent(BookEditUiEvent.MoodSearchQueryChanged(it)) },
        onSelect = { chip ->
            state.moodSearchResults.firstOrNull { it.id == chip.id }?.let { onEvent(BookEditUiEvent.MoodSelected(it)) }
        },
        onRemove = { chip ->
            state.moods.firstOrNull { it.id == chip.id }?.let { onEvent(BookEditUiEvent.RemoveMood(it)) }
        },
        onCreate = { name -> onEvent(BookEditUiEvent.MoodEntered(name)) },
        placeholder = "Search moods…",
        id = "edit-moods",
    )
    if (state.isAdmin) {
        // A held book leaves the inbox the moment it is curated — the server releases on curation —
        // so the field says so before the admin chooses (spec §9).
        if (state.isHeld) {
            P(attrs = { classes("bke-held-note") }) {
                Icon(WebIcon.Inbox, size = HELD_NOTE_ICON_SIZE)
                Text("Choosing collections releases this book from the inbox.")
            }
        }
        RelationField(
            label = "Collections",
            attached = state.collections.map { it.toChip() },
            query = state.collectionSearchQuery,
            results = state.collectionSearchResults.map { it.toChip() },
            onQueryChange = { onEvent(BookEditUiEvent.CollectionSearchQueryChanged(it)) },
            onSelect = { chip ->
                state.collectionSearchResults.firstOrNull { it.id == chip.id }?.let {
                    onEvent(
                        BookEditUiEvent.CollectionSelected(it),
                    )
                }
            },
            onRemove = { chip ->
                state.collections.firstOrNull { it.id == chip.id }?.let {
                    onEvent(
                        BookEditUiEvent.RemoveCollection(it),
                    )
                }
            },
            placeholder = "Search collections…",
            id = "edit-collections",
        )
    }
}

/**
 * Contributors, one section per role.
 *
 * A contributor is keyed by NAME rather than id, because a newly-typed one has no id until Save —
 * [com.calypsan.listenup.client.domain.model.EditableContributor]'s `id` is nullable for exactly
 * that reason, and keying on it would make a just-added author unremovable.
 *
 * Only authors, narrators and roles already in use are shown, plus whatever the reader opens: a book with an author and a
 * narrator should not present eight empty boxes for adapters and illustrators.
 */
@Composable
private fun ContributorFields(
    state: BookEditForm,
    onEvent: (BookEditUiEvent) -> Unit,
) {
    state.visibleRoles.sortedBy { it.ordinal }.forEach { role ->
        key(role) {
            val attached = state.contributorsForRole(role)
            val isNarrators = role == ContributorRole.NARRATOR
            Div(attrs = { classes("rel-section") }) {
                RelationField(
                    label = "${role.displayName}s",
                    attached = attached.map { RelationChip(id = it.name, label = it.name) },
                    query = state.roleSearchQueries[role].orEmpty(),
                    results =
                        state.roleSearchResults[role]
                            .orEmpty()
                            .map { RelationChip(id = it.id, label = it.name, subtitle = booksLabel(it.bookCount)) },
                    loading = state.roleSearchLoading[role] == true,
                    offline = state.roleOfflineResults[role] == true,
                    onQueryChange = { onEvent(BookEditUiEvent.RoleSearchQueryChanged(role, it)) },
                    onSelect = { chip ->
                        state.roleSearchResults[role]
                            .orEmpty()
                            .firstOrNull { it.id == chip.id }
                            ?.let { onEvent(BookEditUiEvent.RoleContributorSelected(role, it)) }
                    },
                    onRemove = { chip ->
                        attached
                            .firstOrNull { it.name == chip.id }
                            ?.let { onEvent(BookEditUiEvent.RemoveContributor(it, role)) }
                    },
                    onCreate = { name -> onEvent(BookEditUiEvent.RoleContributorEntered(role, name)) },
                    placeholder = "Add ${indefiniteArticle(role.displayName)} ${role.displayName.lowercase()}…",
                    id = "edit-role-${role.name.lowercase()}",
                    enabled = !(isNarrators && state.narratedByAi),
                    options = ifOrNull(isNarrators) { { NarratedByAiField(state, onEvent) } },
                )
                if (state.canClearRole(role)) {
                    Button(attrs = {
                        classes("rel-drop")
                        attr("type", "button")
                        onClick { onEvent(BookEditUiEvent.RemoveRoleSection(role)) }
                    }) { Text("Remove all ${role.displayName.lowercase()}s") }
                }
            }
        }
    }

    val hidden = ContributorRole.entries.filter { it.isAssignable && it !in state.visibleRoles }
    if (hidden.isNotEmpty()) {
        Div(attrs = { classes("rel-add-roles") }) {
            hidden.forEach { role ->
                Button(attrs = {
                    classes("rel-add-role")
                    attr("type", "button")
                    onClick { onEvent(BookEditUiEvent.AddRoleSection(role)) }
                }) { Text("+ ${role.displayName}") }
            }
        }
    }
}

/**
 * "Narrated by AI", and under it who ticked it or what saving does. Read out when that sentence changes, because the
 * change happens away from the box that made it.
 */
@Composable
private fun NarratedByAiField(
    state: BookEditForm,
    onEvent: (BookEditUiEvent) -> Unit,
) {
    val sentence = state.aiNarrationNote?.let(AiNarrationWords::underCheckbox)
    Div(attrs = { classes("bke-ai") }) {
        CheckboxField(
            label = AiNarrationWords.NARRATED_BY_AI,
            checked = state.narratedByAi,
            onChange = { onEvent(BookEditUiEvent.NarratedByAiChanged(it)) },
            id = "edit-narrated-by-ai",
            describedBy = AI_NARRATION_NOTE_ID.takeIf { sentence != null },
        )
        // Always here, even empty: a live region that arrives together with its words is not read out.
        P(attrs = {
            id(AI_NARRATION_NOTE_ID)
            attr("aria-live", "polite")
        }) { sentence?.let { Text(it) } }
    }
}

private const val AI_NARRATION_NOTE_ID = "edit-narrated-by-ai-note"

/**
 * "a" or "an" for [word].
 *
 * Six of the ten contributor roles start with a vowel — author, editor, illustrator, adapter,
 * afterword, introduction — so a hardcoded "a" is wrong more often than it is right.
 */
private fun indefiniteArticle(word: String): String =
    if (word.firstOrNull()?.lowercaseChar() in ['a', 'e', 'i', 'o', 'u']) "an" else "a"

/**
 * Series, with this book's place in each.
 *
 * Keyed by name for the same reason contributors are — a series typed in here has no id until it
 * is saved. The sequence is free text rather than a number box: "1.5" and "0" are both real
 * positions in real series, and so is "Prequel".
 */
@Composable
private fun SeriesFields(
    state: BookEditForm,
    onEvent: (BookEditUiEvent) -> Unit,
) {
    RelationField(
        label = "Series",
        attached = state.series.map { RelationChip(id = it.name, label = it.name) },
        query = state.seriesSearchQuery,
        results =
            state.seriesSearchResults.map {
                RelationChip(id = it.id, label = it.name, subtitle = seriesResultSubtitle(it))
            },
        loading = state.seriesSearchLoading,
        offline = state.seriesOfflineResult,
        onQueryChange = { onEvent(BookEditUiEvent.SeriesSearchQueryChanged(it)) },
        onSelect = { chip ->
            state.seriesSearchResults
                .firstOrNull { it.id == chip.id }
                ?.let { onEvent(BookEditUiEvent.SeriesSelected(it)) }
        },
        onRemove = { chip ->
            state.series.firstOrNull { it.name == chip.id }?.let { onEvent(BookEditUiEvent.RemoveSeries(it)) }
        },
        onCreate = { name -> onEvent(BookEditUiEvent.SeriesEntered(name)) },
        placeholder = "Search series…",
        id = "edit-series",
    ) { chip ->
        val series = state.series.firstOrNull { it.name == chip.id }
        if (series != null) {
            Input(type = InputType.Text) {
                classes("rel-seq")
                value(series.sequence.orEmpty())
                attr("placeholder", "#")
                attr("aria-label", "Position in ${series.name}")
                onInput { event -> onEvent(BookEditUiEvent.SeriesSequenceChanged(series, event.value)) }
            }
        }
    }
}

/** ISBN, ASIN and the abridged flag — rarely touched, so they sit below the fold. */
@Composable
private fun IdentifierFields(
    state: BookEditForm,
    onEvent: (BookEditUiEvent) -> Unit,
) {
    Div(attrs = { classes("edit-grid") }) {
        Field(
            label = "ISBN",
            value = state.isbn,
            onInput = { onEvent(BookEditUiEvent.IsbnChanged(it)) },
            id = "edit-isbn",
        )
        Field(
            label = "ASIN",
            value = state.asin,
            onInput = { onEvent(BookEditUiEvent.AsinChanged(it)) },
            id = "edit-asin",
        )
    }
    CheckboxField(
        label = "Abridged",
        checked = state.abridged,
        onChange = { onEvent(BookEditUiEvent.AbridgedChanged(it)) },
        id = "edit-abridged",
    )
}

/**
 * When this book joined the library.
 *
 * A native `<input type="date">` rather than a dialog: the browser already owns a date picker, and
 * the field is also typeable, which a tap-to-open dialog is not.
 *
 * ⛔ UTC in both directions, not local time. `addedAt` is a real timestamp from the scanner, and
 * Android reads it through `rememberDatePickerState`, which interprets millis as UTC. Rendering the
 * LOCAL date here would show a different day than Android does for any book added near midnight —
 * and worse, re-saving would shift the stored value by the reader's offset every time the form was
 * opened and saved.
 */
@Composable
private fun LibraryFields(
    state: BookEditForm,
    onEvent: (BookEditUiEvent) -> Unit,
) {
    DateField(
        label = "Date Added",
        value = state.addedAt?.let(::toDateInputValue).orEmpty(),
        onInput = { text -> onEvent(BookEditUiEvent.AddedAtChanged(fromDateInputValue(text))) },
        id = "edit-added-at",
    )
}

/** Epoch millis → the `yyyy-MM-dd` an `<input type="date">` reads, in UTC. */
private fun toDateInputValue(epochMillis: Long): String {
    val date = Date(epochMillis.toDouble())
    val year = date.getUTCFullYear()
    val month = date.getUTCMonth() + 1
    val day = date.getUTCDate()
    return "$year-${month.pad()}-${day.pad()}"
}

/**
 * `yyyy-MM-dd` → epoch millis at UTC midnight, or null when the field is empty.
 *
 * Null rather than 0: clearing the field means "this book has no recorded date", and epoch 0 is
 * 1 January 1970, which the form would then show as a real answer.
 */
private fun fromDateInputValue(text: String): Long? {
    if (text.isBlank()) return null
    val parts = text.split("-")
    if (parts.size != DATE_PARTS) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    val day = parts[2].toIntOrNull() ?: return null
    return Date.UTC(year = year, month = month - 1, day = day).toLong()
}

private fun Int.pad(): String = toString().padStart(2, '0')

private const val DATE_PARTS = 3
private const val HELD_NOTE_ICON_SIZE = 16

/**
 * Save and Cancel.
 *
 * Save is disabled while a save is in flight and says so, because the alternative — an enabled
 * button that quietly does nothing on the second press — is the shape that produces duplicate
 * writes and reports success for a request nobody made.
 *
 * Cancel asks "discard changes?" while the form holds a draft, as both native clients do; [onCancel]
 * is the guarded leave.
 */
@Composable
private fun EditActions(
    isSaving: Boolean,
    onCancel: () -> Unit,
) {
    Div(attrs = { classes("edit-actions") }) {
        // ⛔ type=button is not decoration. A <button> with no type defaults to SUBMIT, so inside
        // the form this would save the very edits Cancel exists to discard.
        Button(
            kind = ButtonKind.Secondary,
            onClick = { onCancel() },
            enabled = !isSaving,
        ) { Text("Cancel") }
        // No onClick: submitting the form is what saves, for click and Enter alike.
        Button(
            kind = ButtonKind.Primary,
            submit = true,
            enabled = !isSaving,
        ) { Text(if (isSaving) "Saving…" else "Save") }
    }
}

/**
 * Built once: the shared list is a couple of hundred entries and rebuilding it per keystroke
 * would re-render every option on every edit to any field on the page.
 */
private val LANGUAGE_OPTIONS: List<SelectOption> =
    Language.getAllLanguages().map { SelectOption(value = it.code, label = it.name) }
