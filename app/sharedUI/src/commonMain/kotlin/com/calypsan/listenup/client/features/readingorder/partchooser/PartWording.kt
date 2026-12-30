package com.calypsan.listenup.client.features.readingorder.partchooser

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.features.bookdetail.components.partNames
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.features.seriesdetail.components.META_SEPARATOR
import com.calypsan.listenup.client.presentation.readingorder.ChooserChapterUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartEnd
import com.calypsan.listenup.client.presentation.readingorder.PartOverlapUi
import kotlin.time.Duration.Companion.milliseconds
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_chapter_count
import listenup.composeapp.generated.resources.book_detail_chapter_count_one
import listenup.composeapp.generated.resources.part_chapters_short
import listenup.composeapp.generated.resources.part_chooser_chapter_a11y
import listenup.composeapp.generated.resources.part_chooser_choose_one
import listenup.composeapp.generated.resources.part_chooser_chosen_a11y
import listenup.composeapp.generated.resources.part_chooser_chosen_one_a11y
import listenup.composeapp.generated.resources.part_chooser_not_chosen
import listenup.composeapp.generated.resources.part_chooser_overlap
import listenup.composeapp.generated.resources.part_chooser_overlap_one
import listenup.composeapp.generated.resources.part_chooser_overlap_some
import org.jetbrains.compose.resources.stringResource

/** "Ch 73 · 1m", or "1m" for a chapter without a number. */
@Composable
internal fun ChooserChapterUi.detail(): String =
    listOfNotNull(
        number?.let { stringResource(Res.string.part_chapters_short, it.toString()) },
        shortDuration(durationMs),
    ).joinToString(META_SEPARATOR)

/** "Chapter 16. Chapter 89 of 90, 46 minutes." [total] is the number of the book's last numbered chapter. */
@Composable
internal fun ChooserChapterUi.spoken(total: Int?): String {
    val length = spokenDuration(durationMs.milliseconds)
    val shownNumber = number
    return if (shownNumber == null || total == null) {
        "$title. $length."
    } else {
        stringResource(Res.string.part_chooser_chapter_a11y, title, shownNumber, total, length)
    }
}

/** What stands under First chapter or Last chapter: "73 · Salt and Ivory", or that there is none yet. */
@Composable
internal fun PartChooserUiState.Chapters.chosenAt(end: PartEnd): String {
    val chapter = if (end == PartEnd.First) first else last
    return when {
        chapter != null -> listOfNotNull(chapter.number, chapter.title).joinToString(META_SEPARATOR)
        marker == end -> stringResource(Res.string.part_chooser_choose_one)
        else -> stringResource(Res.string.part_chooser_not_chosen)
    }
}

/** "17 chapters · 6h 17m". */
@Composable
internal fun PartChooserUiState.Chapters.totalLabel(): String =
    [chapterCountLabel(chapterCount), shortDuration(durationMs)].joinToString(META_SEPARATOR)

/** "Salt and Ivory to Chapter 16. 17 chapters, 6 hours 17 minutes.", or null while nothing is chosen. */
@Composable
internal fun PartChooserUiState.Chapters.spokenChoice(): String? {
    val from = first ?: return null
    val to = last ?: from
    val count = chapterCountLabel(chapterCount)
    val length = spokenDuration(durationMs.milliseconds)
    return if (from.index == to.index) {
        stringResource(Res.string.part_chooser_chosen_one_a11y, from.title, count, length)
    } else {
        stringResource(Res.string.part_chooser_chosen_a11y, from.title, to.title, count, length)
    }
}

/**
 * "Chapter 62 is also in The Ferryman's Bell. That's fine.", or null when the order has none of these chapters yet.
 * Several parts share one line, without numbers: two by name, and how many more.
 */
@Composable
internal fun overlapLabel(overlaps: List<PartOverlapUi>): String? {
    val names = partNames(overlaps.map { it.partName }) ?: return null
    val chapters = overlaps.singleOrNull()?.chapters
    return when {
        chapters == null -> stringResource(Res.string.part_chooser_overlap_some, names)
        chapters.first == chapters.last -> stringResource(Res.string.part_chooser_overlap_one, chapters.first, names)
        else -> stringResource(Res.string.part_chooser_overlap, chapters.first, chapters.last, names)
    }
}

@Composable
private fun chapterCountLabel(count: Int): String =
    if (count == 1) {
        stringResource(Res.string.book_detail_chapter_count_one)
    } else {
        stringResource(Res.string.book_detail_chapter_count, count)
    }
