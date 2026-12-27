package com.calypsan.listenup.client.domain.chapter

import com.calypsan.listenup.client.domain.model.Chapter

/**
 * One line of a book's chapter list, in reading order.
 *
 * Flat rather than nested because every surface draws a flat list and a nested shape would make
 * each of them walk it. [toChapterOutline] is the only producer, so no platform derives grouping
 * itself. Every chapter the audiobook has is a [ChapterRow], but for one with the same name as the
 * part it opens: that one is the [PartHeader]'s own [PartHeader.mergedTrack], so the name stands there once.
 */
sealed interface ChapterOutlineRow {
    /**
     * A Book marker: the heading of one book in an omnibus.
     *
     * @property title the name given to the marker.
     * @property chapterId the chapter carrying the marker, which is the one that opens the book.
     * @property startMs where the book begins.
     */
    data class BookHeader(
        val title: String,
        val chapterId: String,
        val startMs: Long,
    ) : ChapterOutlineRow

    /**
     * A Part marker, drawn above the part's chapters. With a [mergedTrack] it plays from that track, and
     * is current while the track plays; without one it is a plain divider.
     *
     * @property title the name given to the marker.
     * @property chapterId the chapter carrying the marker: the part's identity, and where it starts.
     * @property chapterCount every chapter row in the part, so not the [mergedTrack].
     * @property durationMs the whole part's length, the [mergedTrack] included.
     * @property startMs where the part begins.
     * @property mergedTrack the chapter this header is shown for, or null when the part's first chapter has a
     *   row of its own.
     */
    data class PartHeader(
        val title: String,
        val chapterId: String,
        val chapterCount: Int,
        val durationMs: Long,
        val startMs: Long,
        val mergedTrack: MergedTrack? = null,
    ) : ChapterOutlineRow

    /**
     * A chapter.
     *
     * @property chapter the chapter itself.
     * @property index its 0-based place in the whole list the outline was built from, so a surface
     *   holding a parallel list of the same chapters reaches this one's entry.
     * @property number the number a reader sees: 1-based in audio order, passing over merged tracks,
     *   running on across parts and starting again at 1 at each Book marker.
     */
    data class ChapterRow(
        val chapter: Chapter,
        val index: Int,
        val number: Int,
    ) : ChapterOutlineRow
}

/**
 * A chapter shown as its part's header. It is still a chapter everywhere something acts on one.
 *
 * @property chapter the chapter itself.
 * @property index its 0-based place in the whole list, as [ChapterOutlineRow.ChapterRow.index].
 */
data class MergedTrack(
    val chapter: Chapter,
    val index: Int,
)

/**
 * The outline of an ordered chapter list, built on [groupChapters].
 *
 * Chapters before the first header of a tier sit above it with no header of their own, and a book
 * with no markers comes back as nothing but [ChapterOutlineRow.ChapterRow]s, so a flat book needs no
 * special case at the call site.
 */
fun List<Chapter>.toChapterOutline(): List<ChapterOutlineRow> {
    var index = 0
    return groupChapters().flatMap { book ->
        buildList {
            book.title?.let { title ->
                val opener =
                    book.parts
                        .first()
                        .chapters
                        .first()
                add(ChapterOutlineRow.BookHeader(title, opener.id, opener.startTime))
            }
            var number = 0
            book.parts.forEach { part ->
                val opener = part.chapters.first()
                val merged = MergedTrack(opener, index).takeIf { opener.mergesIntoItsPart() }
                val rows = if (merged == null) part.chapters else part.chapters.drop(1)
                part.title?.let { title ->
                    add(
                        ChapterOutlineRow.PartHeader(
                            title = title,
                            chapterId = opener.id,
                            chapterCount = rows.size,
                            durationMs = part.chapters.sumOf { it.duration },
                            startMs = opener.startTime,
                            mergedTrack = merged,
                        ),
                    )
                }
                if (merged != null) index++
                rows.forEach { chapter -> add(ChapterOutlineRow.ChapterRow(chapter, index++, ++number)) }
            }
        }
    }
}
