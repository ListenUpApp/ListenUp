package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.core.comparableName
import com.calypsan.listenup.client.domain.chapter.WRITTEN_NUMBER
import com.calypsan.listenup.client.domain.model.BookSeries

/** What an entry's row says about where it is from. */
internal sealed interface EntryNote {
    /** A part, "from Winter Tales". */
    data class FromBook(
        val bookTitle: String,
    ) : EntryNote

    /** A part that has its book's own name, which would otherwise read "Winter Tales, from Winter Tales". */
    data object PartOfTheBook : EntryNote

    /** A whole book from another series: "Discworld · Book 4", or only "Discworld" when it has no number there. */
    data class OtherSeries(
        val seriesName: String,
        val sequenceLabel: String?,
    ) : EntryNote

    /** A whole book from outside the order's series that is in no other. */
    data object OutsideThisSeries : EntryNote
}

/** The note for a part called [partName] of the book [bookTitle]. */
internal fun partNote(
    partName: String,
    bookTitle: String,
): EntryNote =
    if (comparableName(partName) == comparableName(bookTitle)) {
        EntryNote.PartOfTheBook
    } else {
        EntryNote.FromBook(bookTitle)
    }

/** The note for a whole book from outside the order's series, which is in [series]. */
internal fun guestNote(series: List<BookSeries>): EntryNote =
    series.firstOrNull()?.let { EntryNote.OtherSeries(it.seriesName, it.sequenceLabel) } ?: EntryNote.OutsideThisSeries

/** The chapters of a part as its row shows them after "Ch": "73–89", or "62" for a single one. */
internal fun chapterNumbers(
    first: Int,
    last: Int,
): String = if (first == last) "$first" else "$first–$last"

/**
 * The name to suggest for a part that starts with the chapter [firstChapterTitle]: that chapter's name, without the
 * "Part 1:" and the year some books put before a story's name. Null when the chapter has no name.
 */
internal fun suggestedPartName(firstChapterTitle: String): String? =
    firstChapterTitle.withPlainSpaces().replace(NUMBER_BEFORE_NAME, "").ifEmpty { null }

/** "Part 2: " before a name, and the year in "Part 2: 1956: Lucky Tom". */
internal val NUMBER_BEFORE_NAME =
    Regex("""^part +$WRITTEN_NUMBER *[:.–—-] +(?:[0-9]{4}: +)?(?=[^ ])""", RegexOption.IGNORE_CASE)

/**
 * This name without spaces around it, and with every other kind of space as a plain one. Which spaces `\s` means, and
 * which letters `\w` and `\b` mean, differs between Android, the browser and the other platforms, so the patterns for
 * chapter names use none of them.
 */
internal fun String.withPlainSpaces(): String = trim().map { if (it.isWhitespace()) ' ' else it }.joinToString("")
