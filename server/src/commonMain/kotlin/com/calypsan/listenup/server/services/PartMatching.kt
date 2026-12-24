package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.server.auth.normalizeNfc
import kotlin.math.abs

/** Two starts this close are the same place in the book: re-encoding moves a chapter by a fraction of a second. */
private const val SAME_START_MS = 2_000L

/** How far a chapter whose name repeats in the book ("Chapter 1") may have moved and still be the one meant. */
private const val REPEATED_NAME_REACH_MS = 60_000L

/**
 * One chapter as a part of a book sees it.
 *
 * @property chapter its number, name and start.
 * @property endMs where it ends: where the next one starts, or, for the last one, where the book ends.
 */
internal data class ChapterSpan(
    val chapter: ReadingOrderPartChapter,
    val endMs: Long,
)

/** Where a part starts and ends in its book: its first and last chapter, and the end of the last. */
internal data class PartEnds(
    val first: ReadingOrderPartChapter,
    val last: ReadingOrderPartChapter,
    val endMs: Long,
)

/** A chapter as stored: its name, start and length. */
internal data class StoredChapter(
    val title: String,
    val startMs: Long,
    val durationMs: Long,
)

/**
 * Finds the first and last chapter of a part of a book (#1728) among the chapters the book has now. It runs on the
 * server only, so that every device agrees, and before the old chapters are forgotten.
 */
internal class PartMatching(
    private val spans: List<ChapterSpan>,
) {
    /** The part from [first] to [last], or null unless the book has both exactly as given, the first one first. */
    fun exactly(
        first: ReadingOrderPartChapter,
        last: ReadingOrderPartChapter,
    ): PartEnds? = between(spans.find { it.chapter == first }, spans.find { it.chapter == last })

    /**
     * The part that ran from [first] to [last] before the chapters changed, where it is now; null when either end can't
     * be found, or the last one no longer comes after the first.
     */
    fun again(
        first: ReadingOrderPartChapter,
        last: ReadingOrderPartChapter,
    ): PartEnds? = between(find(first), find(last))

    private fun between(
        first: ChapterSpan?,
        last: ChapterSpan?,
    ): PartEnds? =
        if (first == null || last == null) {
            null
        } else {
            PartEnds(first.chapter, last.chapter, last.endMs)
                .takeIf { first.chapter.number <= last.chapter.number && it.endMs > it.first.startMs }
        }

    /**
     * [old] among the chapters there are now: by name and place; else by place, because it was renamed; else by name,
     * because it moved. A name the book uses more than once has to be near its old place, and alone there.
     */
    private fun find(old: ReadingOrderPartChapter): ChapterSpan? {
        val name = old.title.comparable()
        val sameName = if (name.isEmpty()) [] else spans.filter { it.chapter.title.comparable() == name }

        fun ChapterSpan.distance() = abs(chapter.startMs - old.startMs)

        fun List<ChapterSpan>.atTheSamePlace() = filter { it.distance() <= SAME_START_MS }.minByOrNull { it.distance() }

        return sameName.atTheSamePlace()
            ?: spans.atTheSamePlace()
            ?: sameName.singleOrNull()
            ?: sameName.singleOrNull { it.distance() <= REPEATED_NAME_REACH_MS }
    }

    companion object {
        /** A matching over [chapters], first to last, of a book that is [bookDurationMs] long. */
        fun of(
            chapters: List<StoredChapter>,
            bookDurationMs: Long,
        ): PartMatching =
            PartMatching(
                chapters.mapIndexed { i, chapter ->
                    ChapterSpan(
                        chapter = ReadingOrderPartChapter(i + 1, chapter.title, chapter.startMs),
                        endMs =
                            chapters.getOrNull(i + 1)?.startMs
                                ?: bookDurationMs.takeIf { it > chapter.startMs }
                                ?: (chapter.startMs + chapter.durationMs),
                    )
                },
            )
    }
}

/** A chapter's name as two scans are compared: case, spaces and punctuation come and go between them. */
private fun String.comparable(): String = normalizeNfc(lowercase()).filter { it.isLetterOrDigit() }
