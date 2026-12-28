package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.player.PickedPart
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.PrimaryAction
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState

/**
 * What a book's page says.
 *
 * @property narratedByAi Whether an AI voice reads it; the book then names no narrator.
 */
internal data class TvBookContent(
    val book: TvBook,
    val narrators: String?,
    val narratedByAi: Boolean,
    val durationMs: Long,
    val series: TvBookSeries?,
    val description: String?,
    val year: Int?,
    val people: List<TvCredit>,
    val progress: Float?,
    val leftMs: Long?,
    /** The part of the book that Play goes on with, or null for the book itself. */
    val picked: PickedPart? = null,
    val isFinished: Boolean,
    val action: PrimaryAction,
    val chapters: List<TvBookChapter>,
)

/**
 * One stop in a book's list of chapters.
 *
 * @property number The number it is shown with, or null when it is shown as the heading of [part].
 * @property part The part it is the heading of, or null for an ordinary row.
 * @property headings The books and parts that begin here, which stand over it and can't be chosen.
 */
internal data class TvBookChapter(
    val chapter: ChapterUiModel,
    val number: Int?,
    val part: ChapterOutlineRow.PartHeader? = null,
    val headings: List<ChapterOutlineRow> = [],
)

/** Somebody who wrote or read it. */
internal data class TvCredit(
    val contributorId: String,
    val name: String,
    val isNarrator: Boolean,
)

/**
 * The series a book belongs to.
 *
 * @property number Its place in it, when it has one.
 * @property total How many there are, when the numbers in the library say so: "Book 7 of 2" helps nobody.
 * @property others The other books in it, beginning with the next one after a finished book.
 */
internal data class TvBookSeries(
    val name: String,
    val number: String?,
    val total: Int?,
    val others: List<TvCell>,
)

/**
 * @param series The page of the book's series, once it is there.
 * @param picked The part of it that Play goes on with, or null for the book itself.
 */
internal fun BookDetailUiState.Ready.onTelevision(
    series: SeriesDetailUiState,
    picked: PickedPart? = null,
): TvBookContent =
    TvBookContent(
        book =
            TvBook(
                id = book.id.value,
                title = book.title,
                authors = book.authorNames.ifBlank { null },
                coverPath = book.coverPath,
                coverHash = book.coverHash,
            ),
        narrators = narrators.ifBlank { null },
        narratedByAi = book.narratedByAi,
        durationMs = book.duration,
        series =
            seriesPaths.firstOrNull()?.let { path ->
                bookSeries(
                    name = path.seriesName,
                    number = path.sequence,
                    page = (series as? SeriesDetailUiState.Ready)?.takeIf { it.seriesId == path.seriesId },
                )
            },
        description = descriptionText.ifBlank { null },
        year = year,
        people =
            book.authors.map { TvCredit(it.id, it.name, isNarrator = false) } +
                book.narrators.map { TvCredit(it.id, it.name, isNarrator = true) },
        progress = progress,
        leftMs = timeRemainingMs,
        picked = picked,
        isFinished = isComplete,
        action = primaryAction,
        chapters = chapterStops(),
    )

/** The chapters as the book's page lists them everywhere: by the shared outline when the book has parts. */
private fun BookDetailUiState.Ready.chapterStops(): List<TvBookChapter> {
    val rows =
        groupedChapters?.rows
            ?: return chapters.mapIndexed { index, chapter -> TvBookChapter(chapter, number = index + 1) }
    var headings: List<ChapterOutlineRow> = []
    return rows.mapNotNull { row ->
        val stop =
            when (row) {
                is ChapterOutlineRow.BookHeader -> {
                    null
                }

                is ChapterOutlineRow.PartHeader -> {
                    row.mergedTrack?.let {
                        TvBookChapter(chapters[it.index], number = null, part = row)
                    }
                }

                is ChapterOutlineRow.ChapterRow -> {
                    TvBookChapter(chapters[row.index], number = row.number)
                }
            }
        val over = headings
        headings = if (stop == null) over + row else []
        stop?.copy(headings = over)
    }
}

private fun BookDetailUiState.Ready.bookSeries(
    name: String,
    number: String?,
    page: SeriesDetailUiState.Ready?,
): TvBookSeries {
    val cells = page?.cells().orEmpty()
    val numbers =
        page?.books.orEmpty().map { each ->
            each.series
                .firstOrNull { it.seriesId == page?.seriesId }
                ?.sequenceLabel
                ?.toIntOrNull()
        }
    val here = cells.indexOfFirst { it.book.id == book.id.value }
    val before = cells.take(here.coerceAtLeast(0))
    val after = cells.drop(here + 1)
    return TvBookSeries(
        name = name,
        number = number,
        total = numbers.size.takeIf { total -> total > 0 && numbers.all { it != null && it <= total } },
        others = if (isComplete) after + before else before + after,
    )
}
