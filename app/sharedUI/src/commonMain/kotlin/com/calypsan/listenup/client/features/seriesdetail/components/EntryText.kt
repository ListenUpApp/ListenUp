package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_chapter_a11y
import listenup.composeapp.generated.resources.part_chapters_a11y
import listenup.composeapp.generated.resources.part_chapters_short
import listenup.composeapp.generated.resources.part_from
import listenup.composeapp.generated.resources.part_of_the_book
import listenup.composeapp.generated.resources.series_also_in
import listenup.composeapp.generated.resources.series_continue_where
import listenup.composeapp.generated.resources.series_order_outside
import org.jetbrains.compose.resources.stringResource

/**
 * The line under the title of an order's entry: "Mistborn Era 1 · Book 2", "from Winter Tales · Ch 73–89", "Outside this
 * series".
 */
@Composable
internal fun entryLine(row: OrderedBookRow): String = withChapters(entryNote(row), row.part?.chapters)

/** The same for a part away from its order. */
@Composable
internal fun entryLine(
    note: EntryNote,
    chapters: ShownChapters?,
): String = withChapters(noteLabel(note), chapters)

/** [entryLine] as a screen reader says it: "from Winter Tales, chapters 73 to 89". */
@Composable
internal fun spokenEntryLine(row: OrderedBookRow): String = withSpokenChapters(entryNote(row), row.part?.chapters)

/** The same for a part away from its order. */
@Composable
internal fun spokenEntryLine(
    note: EntryNote,
    chapters: ShownChapters?,
): String = withSpokenChapters(noteLabel(note), chapters)

@Composable
private fun entryNote(row: OrderedBookRow): String = row.note?.let { noteLabel(it) } ?: placeLabel(row.place)

@Composable
private fun withChapters(
    note: String,
    chapters: ShownChapters?,
): String =
    listOfNotNull(note, chapters?.let { stringResource(Res.string.part_chapters_short, it.label) })
        .joinToString(META_SEPARATOR)

@Composable
private fun withSpokenChapters(
    note: String,
    chapters: ShownChapters?,
): String =
    when {
        chapters == null -> note
        chapters.first == chapters.last -> stringResource(Res.string.part_chapter_a11y, note, chapters.first)
        else -> stringResource(Res.string.part_chapters_a11y, note, chapters.first, chapters.last)
    }

/** Where an entry is from, when its place among the order's series doesn't say it. */
@Composable
private fun noteLabel(note: EntryNote): String =
    when (note) {
        is EntryNote.FromBook -> {
            stringResource(Res.string.part_from, note.bookTitle)
        }

        is EntryNote.PartOfTheBook -> {
            stringResource(Res.string.part_of_the_book)
        }

        is EntryNote.OtherSeries -> {
            placeLabel(BookPlaceUi(note.seriesName, isAlsoIn = false, sequence = note.sequenceLabel))
        }

        is EntryNote.OutsideThisSeries -> {
            stringResource(Res.string.series_order_outside)
        }
    }

/** "Mistborn Era 1 · Book 2", "Also in Cosmere", or the series' name alone. */
@Composable
internal fun placeLabel(place: BookPlaceUi): String {
    val sequence = place.sequence
    return when {
        sequence != null -> stringResource(Res.string.series_continue_where, place.seriesName, sequence)
        place.isAlsoIn -> stringResource(Res.string.series_also_in, place.seriesName)
        else -> place.seriesName
    }
}
