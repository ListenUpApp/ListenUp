package com.calypsan.listenup.web.features.narration

import com.calypsan.listenup.client.presentation.bookedit.AiNarrationNote

/** What the web says about a book an AI voice reads, word for word as the other apps do (en.json). */
internal object AiNarrationWords {
    /** Where a book's narrators would stand (book.narrated_by_ai). Never a link: there is nobody to go to. */
    const val NARRATED_BY_AI = "Narrated by AI"

    /** Who reads a book, on one line: "Read by Kate Reading", or the AI voice. Null when the book names nobody. */
    fun narratorLine(
        names: String?,
        narratedByAi: Boolean,
    ): String? =
        when {
            narratedByAi -> NARRATED_BY_AI
            names.isNullOrBlank() -> null
            else -> "Read by $names"
        }

    /** The same inside a longer line, such as a tooltip: "read by Kate Reading". */
    fun narratorPart(
        names: String?,
        narratedByAi: Boolean,
    ): String? = if (narratedByAi) NARRATED_BY_AI else names?.takeIf { it.isNotBlank() }?.let { "read by $it" }

    /** Under a proposed "Narrated by AI", so nobody wonders where it came from (match.ai_narration_from_audible). */
    const val FROM_AUDIBLE = "Audible names Virtual Voice, its AI voice."

    /** Over the offer on Virtual Voice's page (contributor.ai_voice_title). */
    const val CARD_TITLE = "An AI voice, not a person"

    /** The one sentence under the editor's checkbox (book.edit_ai_ticked_*). */
    fun underCheckbox(note: AiNarrationNote): String =
        when (note) {
            AiNarrationNote.TickedFromDetails -> {
                "Ticked for you: this book’s details name Virtual Voice, Audible’s AI voice. Untick if that’s wrong."
            }

            AiNarrationNote.TakesNarratorsOff -> {
                "Saving takes the narrators below off this book. Untick to keep them."
            }

            AiNarrationNote.UntickToAddNarrators -> {
                "Untick to add narrators."
            }
        }

    /** What marking its [books] books would do (contributor.ai_voice_body). */
    fun cardBody(books: Int): String =
        if (books == 1) {
            "Virtual Voice is Audible’s name for its AI voice. Its book can say “Narrated by AI” instead."
        } else {
            "Virtual Voice is Audible’s name for its AI voice. Its $books books can say “Narrated by AI” instead."
        }

    /** The button that asks, and the one that does it (contributor.ai_voice_mark). */
    fun mark(books: Int): String = if (books == 1) "Mark 1 book" else "Mark $books books"

    /** The question (contributor.ai_voice_confirm_title). */
    fun confirmTitle(books: Int): String = "${mark(books)} as narrated by AI?"

    /** What saying yes does, and how to go back (contributor.ai_voice_confirm_body). */
    fun confirmBody(books: Int): String =
        if (books == 1) {
            "Virtual Voice comes off this book and leaves your narrators. You can untick the book again."
        } else {
            "Virtual Voice comes off these books and leaves your narrators. " +
                "There is no undo for all $books at once, but you can untick each book."
        }
}
