package com.calypsan.listenup.client.presentation.bookdetail

import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.domain.chapter.toChapterOutline
import com.calypsan.listenup.client.domain.model.Chapter

/**
 * A marked book's chapters as Book Detail draws them. Only a book with markers has one: a flat book
 * has none, and every surface draws its plain list exactly as it always has.
 *
 * Rendering a [ChapterOutlineRow.ChapterRow] needs nothing but its [ChapterOutlineRow.ChapterRow.index],
 * which indexes [BookDetailUiState.Ready.chapters], and its [ChapterOutlineRow.ChapterRow.number], which
 * is the number to show. A [ChapterOutlineRow.PartHeader] with a merged track is a button that plays it.
 *
 * @property rows the whole outline, for "All N chapters".
 * @property previewRows the collapsed list: five numbered chapters around the current one, headed by the
 *   book and part they start inside, with a header wherever the window crosses into another book or part.
 *   Headers never take one's place in the five. While a merged track is current, its header is always here.
 */
data class GroupedChapters(
    val rows: List<ChapterOutlineRow>,
    val previewRows: List<ChapterOutlineRow>,
) {
    /** Whether [previewRows] leaves anything out, so there is a longer list to open. */
    val hasMore: Boolean get() = previewRows.size < rows.size

    /** The chapters [previewRows] shows, merged tracks among them: the readers on any other are "beyond". */
    val previewChapterIds: List<String> get() = previewRows.mapNotNull { it.shownChapter?.id }
}

/**
 * This book's [GroupedChapters], or null when it has no markers.
 *
 * @param currentIndex the current chapter's index in the receiver; null when there is none.
 */
fun List<Chapter>.groupedChapters(currentIndex: Int?): GroupedChapters? {
    val rows = toChapterOutline()
    if (rows.all { it is ChapterOutlineRow.ChapterRow }) return null
    return GroupedChapters(rows = rows, previewRows = rows.previewAround(currentIndex?.let(::getOrNull)))
}

private fun List<ChapterOutlineRow>.previewAround(current: Chapter?): List<ChapterOutlineRow> {
    val numbered = indices.filter { this[it] is ChapterOutlineRow.ChapterRow }
    if (numbered.size <= CHAPTER_WINDOW_SIZE) return this

    val here = if (current == null) -1 else indexOfFirst { it.shownChapter == current }
    // In a merged track there is no row to centre on: the next one is the nearest to come.
    val centre = numbered.indexOfFirst { it >= here }.let { next -> if (next < 0) numbered.lastIndex else next }
    val window = chapterWindow(numbered, centre)
    // A window at the top starts with whatever stands above the first row; any other starts at its own first row.
    val top = if (window.first() == numbered.first()) 0 else window.first()
    val first = if (here < 0) top else minOf(top, here)
    return headersAbove(first) + subList(first, maxOf(window.last(), here) + 1)
}

/** The chapter this row plays: its own, or the one merged into a header. Null for a header that is only a heading. */
private val ChapterOutlineRow.shownChapter: Chapter?
    get() =
        when (this) {
            is ChapterOutlineRow.ChapterRow -> chapter
            is ChapterOutlineRow.PartHeader -> mergedTrack?.chapter
            is ChapterOutlineRow.BookHeader -> null
        }

/**
 * The headers of the book and part the row at [index] sits inside, book first, when they come before
 * it with other rows between: the ones a window opening at [index] would otherwise leave out.
 */
private fun List<ChapterOutlineRow>.headersAbove(index: Int): List<ChapterOutlineRow> {
    val before = subList(0, index)
    val book = before.indexOfLast { it is ChapterOutlineRow.BookHeader }
    val part =
        before
            .indexOfLast { it is ChapterOutlineRow.PartHeader }
            .takeIf { it > book && this[index] is ChapterOutlineRow.ChapterRow }
    return listOfNotNull(before.getOrNull(book), part?.let(before::get))
}

/** The part [chapterId] sits in, for the resume line; null outside any part, and for a part's merged track, which has its name. */
internal fun GroupedChapters.partTitleOf(chapterId: String): String? {
    val at = rows.indexOfFirst { it is ChapterOutlineRow.ChapterRow && it.chapter.id == chapterId }
    if (at < 0) return null
    return rows
        .subList(0, at)
        .lastOrNull { it is ChapterOutlineRow.PartHeader || it is ChapterOutlineRow.BookHeader }
        .let { it as? ChapterOutlineRow.PartHeader }
        ?.title
}
