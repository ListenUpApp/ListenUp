package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.core.comparableName
import com.calypsan.listenup.client.domain.chapter.ChapterNumbering
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.chapter.WRITTEN_NUMBER
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.Chapter

/** What the row of a part or of a book from outside the order's series says about where it is from. */
sealed interface EntryNote {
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

/** The note for a part called [partName] of the book [bookTitle], wherever it is named: a row, the player, Home. */
fun partNote(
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

/**
 * The numbers of the chapters a part runs from and to, as the book page shows them.
 *
 * @property last the same as [first] for a single chapter.
 */
data class ShownChapters(
    val first: Int,
    val last: Int,
) {
    /** What a part's row shows after "Ch": "73–89", or "62" for a single chapter. */
    val label: String get() = if (first == last) "$first" else "$first–$last"
}

/**
 * The numbers of the chapters from the [first] to the [last] place, from 0. These are the numbers the book page shows, so a part that starts with a merged track counts from the
 * chapter after it. Null when no chapter there has a number, or when they are in different books of one audiobook, each
 * with its own numbers.
 */
internal fun List<Chapter>.shownChapterNumbers(
    first: Int,
    last: Int,
): ShownChapters? = ChapterNumbers.of(this).shownChapterNumbers(first, last)

/** [shownChapterNumbers] of the chapters these numbers are for, for a caller that asks more than once. */
internal fun ChapterNumbering.shownChapterNumbers(
    first: Int,
    last: Int,
): ShownChapters? {
    val shown = (first..last).mapNotNull(::numberAt)
    val isRange = shown.isNotEmpty() && shown.zipWithNext().all { [one, next] -> next > one }
    return if (isRange) ShownChapters(shown.first(), shown.last()) else null
}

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
