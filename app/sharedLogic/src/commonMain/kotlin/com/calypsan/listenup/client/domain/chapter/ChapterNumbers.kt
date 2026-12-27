package com.calypsan.listenup.client.domain.chapter

import com.calypsan.listenup.client.domain.model.Chapter

/**
 * The numbers an audiobook's chapters are shown with, looked up by a chapter's place in the whole list.
 *
 * Only for showing: skipping, seeking, the sleep timer and everything else that acts on a chapter goes by its place.
 * Build one with [ChapterNumbers.of].
 */
class ChapterNumbering internal constructor(
    private val places: List<ShownPlace>,
) {
    /** How many chapters the whole audiobook shows a number for. */
    val count: Int = places.count { it.number != null }

    /** The number of the chapter at [index], or null for one that is shown as its part's header, or for no chapter. */
    fun numberAt(index: Int): Int? = places.getOrNull(index)?.number

    /** How many numbered chapters the book around [index] has: the N of "Chapter 3 of N", as numbers restart at each book. */
    fun countAt(index: Int): Int = placesInBookAt(index).count { it.number != null }

    /** The place in the whole list of the chapter numbered [number] in the book around [index], or null when it has none. */
    fun indexOf(
        number: Int,
        index: Int,
    ): Int? {
        val book = places.getOrNull(index)?.book ?: return null
        return places.indexOfFirst { it.book == book && it.number == number }.takeIf { it >= 0 }
    }

    private fun placesInBookAt(index: Int): List<ShownPlace> {
        val book = places.getOrNull(index)?.book ?: return []
        return places.filter { it.book == book }
    }
}

/** What is shown for one chapter: its [number], if it has one, in the [book]th book of the audiobook. */
internal data class ShownPlace(
    val number: Int?,
    val book: Int,
)

/** Reads [ChapterNumbering] off [toChapterOutline]. An object, so Swift Export exposes it as `ChapterNumbers.shared.of(...)`. */
object ChapterNumbers {
    /** The numbers [chapters], in order, are shown with. Pure. */
    fun of(chapters: List<Chapter>): ChapterNumbering {
        var book = 0
        return ChapterNumbering(
            chapters.toChapterOutline().mapNotNull { row ->
                when (row) {
                    is ChapterOutlineRow.BookHeader -> {
                        book++
                        null
                    }

                    is ChapterOutlineRow.PartHeader -> {
                        row.mergedTrack?.let { ShownPlace(number = null, book = book) }
                    }

                    is ChapterOutlineRow.ChapterRow -> {
                        ShownPlace(row.number, book)
                    }
                }
            },
        )
    }
}

/** How many of these rows are chapters with a number: the total every surface shows. */
val List<ChapterOutlineRow>.chapterCount: Int
    get() = count { it is ChapterOutlineRow.ChapterRow }
