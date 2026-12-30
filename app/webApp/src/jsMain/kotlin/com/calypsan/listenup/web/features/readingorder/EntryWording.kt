package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.readingorder.PartPlayOffer
import com.calypsan.listenup.client.presentation.readingorder.PartSheetUiState
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.web.features.bookdetail.calendarDay
import com.calypsan.listenup.web.features.seriesdetail.bookOfSeries
import com.calypsan.listenup.web.features.seriesdetail.facts
import com.calypsan.listenup.web.features.seriesdetail.placeLine
import kotlin.js.Date

// What an entry of a reading order says about itself, wherever it is listed: en.json's `part.*`, word for word.

/** "from Winter Tales · Ch 73–89" for a part, "Lantern Coast · Book 3" for a book. */
internal fun entryLine(row: OrderedBookRow): String = lineOf(row.origin, row.part?.chapters)

/** The same of a part away from its order. */
internal fun entryLine(
    note: EntryNote,
    chapters: ShownChapters?,
): String = lineOf(note.words(), chapters)

/** [entryLine] as a screen reader says it: "from Winter Tales, chapters 73 to 89". */
internal fun spokenLine(
    note: EntryNote,
    chapters: ShownChapters?,
): String = spokenLineOf(note.words(), chapters)

/** "from Winter Tales", "Part of the book", "Lantern Coast · Book 4", "Outside this series". */
internal fun EntryNote.words(): String =
    when (this) {
        is EntryNote.FromBook -> "from $bookTitle"
        EntryNote.PartOfTheBook -> "Part of the book"
        is EntryNote.OtherSeries -> sequenceLabel?.let { bookOfSeries(seriesName, it) } ?: seriesName
        EntryNote.OutsideThisSeries -> "Outside this series"
    }

/** "Ch 73–89", never broken after "Ch". */
internal fun chaptersShort(chapters: ShownChapters): String = "Ch\u00A0${chapters.label}"

/** "17. The Ferry, from Winter Tales, chapters 73 to 89. 39 percent. Up next.": a part's row, said aloud. */
internal fun spokenEntry(
    row: OrderedBookRow,
    progress: EntryProgressUi?,
    isNext: Boolean,
): String =
    listOfNotNull(
        "${row.number}. ${row.title}, ${spokenLineOf(row.origin, row.part?.chapters)}.",
        when (progress) {
            is EntryProgressUi.InProgress -> "${progress.percent} percent."
            EntryProgressUi.Finished -> "Finished."
            null -> null
        },
        "Up next.".takeIf { isNext && progress != EntryProgressUi.Finished },
    ).joinToString(" ")

/** "Not started · 5h 3m", "39% · 3h 50m left", "Finished · 23 Dec", or "Finished with Winter Tales". */
internal fun PartSheetUiState.Ready.progressLine(): String {
    val finishedAt = finishedAtMs
    val begun = progress as? EntryProgressUi.InProgress
    return when {
        isFinishedWithBook -> "Finished with $bookTitle"
        finishedAt != null -> facts("Finished", dayOf(finishedAt))
        begun != null -> facts("${begun.percent}%", "${shortLength(begun.remainingMs)} left")
        else -> facts("Not started", shortLength(durationMs))
    }
}

/** What the button that plays a part says. */
internal val PartPlayOffer.verb: String
    get() =
        when (this) {
            PartPlayOffer.Play -> "Play"
            PartPlayOffer.Continue, PartPlayOffer.ContinueOrStartOver -> "Continue"
            PartPlayOffer.ListenAgain -> "Listen again"
        }

/** "23 Dec", with the year once it is another one. */
private fun dayOf(epochMs: Long): String =
    calendarDay(epochMs, withYear = Date(epochMs.toDouble()).getFullYear() != Date().getFullYear())

/** Where the entry is from: its note, or the book's place among the series. */
private val OrderedBookRow.origin: String get() = note?.words() ?: placeLine(place)

private fun lineOf(
    origin: String,
    chapters: ShownChapters?,
): String = facts(origin, chapters?.let(::chaptersShort))

internal fun spokenLineOf(
    origin: String,
    chapters: ShownChapters?,
): String =
    when {
        chapters == null -> origin
        chapters.first == chapters.last -> "$origin, chapter ${chapters.first}"
        else -> "$origin, chapters ${chapters.first} to ${chapters.last}"
    }
