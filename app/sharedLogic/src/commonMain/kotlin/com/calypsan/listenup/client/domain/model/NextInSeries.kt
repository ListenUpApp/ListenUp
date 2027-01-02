package com.calypsan.listenup.client.domain.model

import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.partNote

/**
 * The book, or the part of one, to go on to after a given book, as Home's cards and Now Playing's finished state draw it: the next in a
 * reading order the reader follows, else the next in its first series. Produced only by `ObserveNextInSeriesUseCase`,
 * so the two can never disagree.
 *
 * @property narratorNames narrators joined with ", ", or null when the book names none.
 * @property narratedByAi whether an AI voice reads it; the book then names no narrator.
 * @property durationMs how long it is: the [part] when there is one, else the book.
 * @property sequenceLabel this book's place in the series as a person writes it ("2", "2.5"), or null.
 * @property order the reading order it comes from, or null when it is simply the next in the series. With an order the
 * label reads "Next in Ultimate Read Order" rather than "Next in the series".
 * @property part the part of the book that is next in the [order], or null for the whole book. Play a part by its entry
 * (`PartStarterViewModel.play`) and a whole book with `PlayerViewModel.playWholeBook`: `playBook` would go on with a part
 * the book was left in.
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
    val part: BookPart? = null,
) {
    /** The name to show: the [part]'s, else the book's. */
    val name: String get() = part?.name ?: title

    /** What to say under the [name] of a [part] about the book it is from, or null for a whole book. */
    val note: EntryNote? get() = part?.let { partNote(partName = it.name, bookTitle = title) }
}

/** The followed reading order a next book comes from, and the book's [number] in it. */
data class NextInOrder(
    val name: String,
    val number: Int,
)
