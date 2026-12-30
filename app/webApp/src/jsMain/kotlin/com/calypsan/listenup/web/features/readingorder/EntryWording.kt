package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.web.features.seriesdetail.bookOfSeries
import com.calypsan.listenup.web.features.seriesdetail.facts
import com.calypsan.listenup.web.features.seriesdetail.placeLine

// What an entry of a reading order says about itself, wherever it is listed: en.json's `part.*`, word for word.

/** "from Winter Tales · Ch 73–89" for a part, "Mistborn Era 1 · Book 3" for a book. */
internal fun entryLine(row: OrderedBookRow): String =
    facts(row.note?.words() ?: placeLine(row.place), row.part?.chapters?.let(::chaptersShort))

/** "from Winter Tales", "Part of the book", "Discworld · Book 4", "Outside this series". */
internal fun EntryNote.words(): String =
    when (this) {
        is EntryNote.FromBook -> "from $bookTitle"
        EntryNote.PartOfTheBook -> "Part of the book"
        is EntryNote.OtherSeries -> sequenceLabel?.let { bookOfSeries(seriesName, it) } ?: seriesName
        EntryNote.OutsideThisSeries -> "Outside this series"
    }

/** "Ch 73–89". */
internal fun chaptersShort(chapters: ShownChapters): String = "Ch ${chapters.label}"

/** "17. Edgedancer, from Arcanum Unbounded, chapters 73 to 89. 39 percent. Up next.": a part's row, said aloud. */
internal fun spokenEntry(
    row: OrderedBookRow,
    progress: EntryProgressUi?,
    isNext: Boolean,
): String {
    val note = row.note?.words() ?: placeLine(row.place)
    return listOfNotNull(
        "${row.number}. ${row.title}, ${row.part?.chapters?.let { spokenChapters(note, it) } ?: note}.",
        when (progress) {
            is EntryProgressUi.InProgress -> "${progress.percent} percent."
            EntryProgressUi.Finished -> "Finished."
            null -> null
        },
        "Up next.".takeIf { isNext && progress != EntryProgressUi.Finished },
    ).joinToString(" ")
}

private fun spokenChapters(
    note: String,
    chapters: ShownChapters,
): String =
    if (chapters.first == chapters.last) {
        "$note, chapter ${chapters.first}"
    } else {
        "$note, chapters ${chapters.first} to ${chapters.last}"
    }
