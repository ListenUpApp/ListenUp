package com.calypsan.listenup.client.presentation.bulkedit

import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookGenreInput
import com.calypsan.listenup.api.dto.BookSeriesInput
import com.calypsan.listenup.api.dto.ContributorRole
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.domain.bulkedit.BulkEdit
import com.calypsan.listenup.client.domain.model.BookListItem

/**
 * What the bulk edit screen shows.
 *
 * A sealed hierarchy rather than one class with nullable fields, so states that cannot coexist
 * cannot be represented.
 */
sealed interface BulkEditUiState {
    /** The selected books are still loading. */
    data object Loading : BulkEditUiState

    /**
     * The form.
     *
     * @property bookCount how many books were actually loaded — the number Apply will change,
     *   and the number on the Apply button.
     * @property requestedCount how many books the user selected. Equal to [bookCount] in the
     *   normal case; larger when a selected book could not be loaded, which happens when one was
     *   deleted from another device between the grid and this screen. The screen shows the
     *   difference rather than quietly editing fewer books than were chosen.
     * @property edits the instructions built so far. Empty means nothing has been touched.
     * @property preview per-instruction counts of books that would actually change.
     * @property changedBookCount how many books would change at least one field — the number on
     *   the Apply button, and the number [BulkEditEvent.Applied] will report. Not the size of the
     *   selection: promising to change 40 books and then reporting 12 updated is the same
     *   overstatement the preview exists to prevent. Not the sum of [preview] counts either,
     *   which would double-count a book two instructions both touch.
     * @property isApplying an apply is in flight.
     * @property sharedPublisher the publisher every selected book already agrees on, or null when
     *   they differ — shown as placeholder text, never as a value.
     * @property sharedPublishYear as [sharedPublisher], for the publication year.
     * @property sharedLanguage as [sharedPublisher], for the language.
     * @property selectionSample the first few loaded books, in the same title order as the rest of
     *   the screen, so the header can show the covers of what is about to be edited. A *sample*,
     *   deliberately: "Edit 37 books" means nothing without the books, and forty covers projected
     *   on every keystroke would mean carrying the whole selection through a state that recomputes
     *   as fast as someone can type. The header names the remainder from [bookCount] instead.
     *   Empty when nothing loaded.
     */
    data class Editing(
        val bookCount: Int,
        val requestedCount: Int = bookCount,
        val edits: List<BulkEdit> = [],
        val preview: List<BulkEditPreviewRow> = [],
        val changedBookCount: Int = 0,
        val isApplying: Boolean = false,
        val sharedPublisher: String? = null,
        val sharedPublishYear: Int? = null,
        val sharedLanguage: String? = null,
        val selectionSample: List<BookListItem> = [],
    ) : BulkEditUiState {
        /** True when applying would change at least one book — and so leaving would discard work. */
        val hasChanges: Boolean get() = changedBookCount > 0

        /** True when applying would change at least one book. */
        val canApply: Boolean get() = hasChanges

        /**
         * What the publisher field shows: the instruction's value, or empty when untouched.
         *
         * The form reads the instruction list rather than holding its own copy of the text, so the
         * two cannot disagree — and "the field has content" and "an instruction exists" stay the
         * same fact rather than two that have to be kept in step.
         */
        val publisherInput: String
            get() =
                edits
                    .filterIsInstance<BulkEdit.SetPublisher>()
                    .lastOrNull()
                    ?.publisher
                    .orEmpty()

        /** What the year field shows, as [publisherInput]. Empty when untouched or not a number. */
        val yearInput: String
            get() =
                edits
                    .filterIsInstance<BulkEdit.SetPublishYear>()
                    .lastOrNull()
                    ?.run { year.toString() }
                    .orEmpty()

        /** What the language field shows, as [publisherInput]. */
        val languageInput: String
            get() =
                edits
                    .filterIsInstance<BulkEdit.SetLanguage>()
                    .lastOrNull()
                    ?.language
                    .orEmpty()

        /** The series chosen, or null when untouched. Read from the instructions, as [publisherInput]. */
        val seriesInput: BookSeriesInput?
            get() =
                edits
                    .filterIsInstance<BulkEdit.AddToSeries>()
                    .lastOrNull()
                    ?.series

        /** The contributors chosen, empty when untouched. */
        val contributorInput: List<BookContributorInput>
            get() =
                edits
                    .filterIsInstance<BulkEdit.AddContributors>()
                    .lastOrNull()
                    ?.contributors
                    .orEmpty()

        /** The genres chosen, empty when untouched. */
        val genreInput: List<BookGenreInput>
            get() =
                edits
                    .filterIsInstance<BulkEdit.AddGenres>()
                    .lastOrNull()
                    ?.genres
                    .orEmpty()

        /** The tag names chosen, empty when untouched. Display names, not slugs. */
        val tagInput: List<String>
            get() =
                edits
                    .filterIsInstance<BulkEdit.AddTags>()
                    .lastOrNull()
                    ?.names
                    .orEmpty()

        /** The mood names chosen, empty when untouched. Display names, as [tagInput]. */
        val moodInput: List<String>
            get() =
                edits
                    .filterIsInstance<BulkEdit.AddMoods>()
                    .lastOrNull()
                    ?.names
                    .orEmpty()
    }
}

/**
 * One line of the "what will this do" summary.
 *
 * The count excludes books the instruction would not change, because a bulk operation has no undo
 * and a number that includes untouched books overstates what Apply does.
 *
 * @property edit the instruction being described.
 * @property affectedCount how many of the selected books it would actually change.
 * @property aiNarratedCount how many of them are narrated by AI and so do not get the narrator this
 *   instruction adds. Zero for every other instruction.
 */
data class BulkEditPreviewRow(
    val edit: BulkEdit,
    val affectedCount: Int,
    val aiNarratedCount: Int = 0,
) {
    /**
     * True when those AI-narrated books are left entirely alone, false when the instruction also
     * adds someone else, such as an author, whom they do get.
     */
    val leavesAiNarratedAlone: Boolean
        get() =
            (edit as? BulkEdit.AddContributors)
                ?.contributors
                .orEmpty()
                .all { it.role.trim().equals(ContributorRole.NARRATOR.apiValue, ignoreCase = true) }
}

/** One-shot outcomes of applying, reacted to once rather than rendered from state. */
sealed interface BulkEditEvent {
    /**
     * Every book was updated.
     *
     * @property changedCount how many of them actually changed.
     */
    data class Applied(
        val changedCount: Int,
    ) : BulkEditEvent

    /**
     * Applying stopped at a failure. The books already committed stand — there is no rollback.
     *
     * @property error the typed reason the run stopped.
     * @property appliedCount how many books were committed before it did.
     */
    data class Failed(
        val error: AppError,
        val appliedCount: Int,
    ) : BulkEditEvent
}
