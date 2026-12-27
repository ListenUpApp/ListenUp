package com.calypsan.listenup.client.domain.model

/**
 * The book to go on to after a given one, as Home's cards and Now Playing's finished state draw it: the next in a
 * reading order the reader follows, else the next in its first series. Produced only by `ObserveNextInSeriesUseCase`,
 * so the two can never disagree.
 *
 * @property narratorNames narrators joined with ", ", or null when the book names none.
 * @property narratedByAi whether an AI voice reads it; the book then names no narrator.
 * @property sequenceLabel this book's place in the series as a person writes it ("2", "2.5"), or null.
 * @property order the reading order it comes from, or null when it is simply the next in the series. With an order the
 * label reads "Next in Ultimate Read Order" rather than "Next in the series".
 */
data class NextInSeries(
    val bookId: String,
    val title: String,
    val coverPath: String?,
    val coverHash: String?,
    val narratorNames: String?,
    val narratedByAi: Boolean = false,
    val seriesName: String,
    val sequenceLabel: String?,
    val durationMs: Long,
    val order: NextInOrder? = null,
)

/** The followed reading order a next book comes from, and the book's [number] in it. */
data class NextInOrder(
    val name: String,
    val number: Int,
)
