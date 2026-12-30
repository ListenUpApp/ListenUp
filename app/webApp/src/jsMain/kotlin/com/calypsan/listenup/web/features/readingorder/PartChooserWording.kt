package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.presentation.readingorder.ChooserChapterUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import com.calypsan.listenup.client.presentation.readingorder.PartOverlapUi
import com.calypsan.listenup.client.presentation.readingorder.PartsAdded
import com.calypsan.listenup.domain.readingorder.ReadingOrderPartName
import com.calypsan.listenup.web.features.nowplaying.spokenDuration
import com.calypsan.listenup.web.features.seriesdetail.facts
import kotlin.time.Duration.Companion.milliseconds

// What the chapter chooser says: en.json's `part_chooser.*`, word for word.

/** The chooser's heading. The book's name comes with its chapters, a moment after the chooser opens. */
internal fun PartChooserUiState.heading(): String =
    when (this) {
        is PartChooserUiState.Closed, is PartChooserUiState.Loading -> "Choose chapters"
        is PartChooserUiState.Stories -> "Parts of $bookTitle"
        is PartChooserUiState.Chapters -> "Choose chapters from $bookTitle"
    }

/** "First chapter" or "Last chapter". */
internal val PartEnd.label: String
    get() =
        when (this) {
            PartEnd.First -> "First chapter"
            PartEnd.Last -> "Last chapter"
        }

/** What choosing a chapter does now, for a screen reader. */
internal val PartEnd.pickLabel: String
    get() =
        when (this) {
            PartEnd.First -> "make it the first chapter"
            PartEnd.Last -> "make it the last chapter"
        }

/** The verb that takes the chosen chapters. */
internal val PartChooserPurpose.verb: String
    get() =
        when (this) {
            PartChooserPurpose.Add -> "Add part"
            PartChooserPurpose.Use -> "Use part"
            PartChooserPurpose.Change -> "Save"
        }

/** "9 stories in this book". */
internal fun storiesHeading(count: Int): String =
    if (count == 1) "1 story in this book" else "$count stories in this book"

/** "Add 9 parts", or "Use 2 parts" for a book that isn't in the order yet. No number while nothing is chosen. */
internal fun PartChooserUiState.Stories.finishLabel(): String {
    val isUse = purpose == PartChooserPurpose.Use
    return when {
        chosenCount == 0 -> if (isUse) "Use part" else "Add"
        else -> "${if (isUse) "Use" else "Add"} ${partCount(chosenCount)}"
    }
}

/** What stands under First chapter or Last chapter: "73 · Edgedancer", or that there is none yet. */
internal fun PartChooserUiState.Chapters.chosenAt(end: PartEnd): String {
    val chapter = if (end == PartEnd.First) first else last
    return when {
        chapter != null -> facts(chapter.number?.toString(), chapter.title)
        marker == end -> "Choose one"
        else -> "Not chosen"
    }
}

/** What to choose next while an end is missing; else how much was chosen, "17 chapters · 6h 17m". */
internal fun PartChooserUiState.Chapters.progressLine(): String =
    when {
        first == null -> "Tap the chapter it starts with"
        last == null -> "Tap the chapter it ends with"
        else -> facts(chapterCount(chapterCount), shortLength(durationMs))
    }

/** "Edgedancer to Chapter 16. 17 chapters, 6 hours 17 minutes.", or null while nothing is chosen. */
internal fun PartChooserUiState.Chapters.spokenChoice(): String? {
    val from = first ?: return null
    val to = last ?: from
    val chapters = if (from.index == to.index) from.title else "${from.title} to ${to.title}"
    return "$chapters. ${chapterCount(chapterCount)}, ${spokenDuration(durationMs)}."
}

/** "Chapter 16. Chapter 89 of 90, 46 minutes." [total] is the number of the book's last numbered chapter. */
internal fun ChooserChapterUi.spoken(total: Int?): String {
    val length = spokenDuration(durationMs)
    val place = number?.let { shown -> total?.let { "Chapter $shown of $it, " } }.orEmpty()
    return "$title. $place$length."
}

/**
 * "Chapter 62 is also in Lucky Tom. That’s fine.", or null when the order has none of these chapters yet. Several parts
 * share one line, without numbers.
 */
internal fun overlapLine(overlaps: List<PartOverlapUi>): String? {
    val names = overlaps.joinToString { it.partName }
    val chapters = overlaps.singleOrNull()?.chapters
    return when {
        overlaps.isEmpty() -> null
        chapters == null -> "Some of these chapters are also in $names. That’s fine."
        chapters.first == chapters.last -> "Chapter ${chapters.first} is also in $names. That’s fine."
        else -> "Chapters ${chapters.first} to ${chapters.last} are also in $names. That’s fine."
    }
}

/** "Added Lucky Tom", "Added 2 parts", or "Added 3 to the order" when whole books came along. */
internal fun partsAdded(added: PartsAdded): String =
    when {
        added.bookCount > 0 -> "Added ${added.names.size + added.bookCount} to the order"
        added.names.size == 1 -> "Added ${added.names.single()}"
        else -> "Added ${added.names.size} parts"
    }

/** What the Undo beside [partsAdded] is for, to someone who hears the button on its own. */
internal fun spokenUndo(added: PartsAdded): String = "Undo: ${partsAdded(added).replaceFirstChar(Char::lowercase)}"

/** Under a name the server would refuse. */
internal const val NAME_TOO_LONG = "Use ${ReadingOrderPartName.MAX_LENGTH} characters or fewer."

internal fun partCount(count: Int): String = if (count == 1) "1 part" else "$count parts"

/** "6h 17m", "46m", or "< 1m". */
internal fun shortLength(ms: Long): String = DurationFormatter.hoursMinutesOrUnderMinute(ms.milliseconds)

private fun chapterCount(count: Int): String = if (count == 1) "1 chapter" else "$count chapters"
