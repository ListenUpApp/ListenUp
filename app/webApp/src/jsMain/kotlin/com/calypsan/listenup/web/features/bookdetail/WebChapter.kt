package com.calypsan.listenup.web.features.bookdetail

import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.GroupedChapters

/**
 * One chapter as the workbench draws it.
 *
 * The shared [ChapterUiModel] is shaped for a list — a formatted duration string and nothing
 * positional. This view needs the opposite: a stable [position] to put in the URL (`?sel=9,10`),
 * the [number] to show (none for a chapter shown as its part's header), and seconds to lay the chapter map out proportionally. Converting once, here, keeps that
 * arithmetic out of the composables.
 */
internal class WebChapter(
    val position: Int,
    val number: Int?,
    val title: String,
    val startSec: Int,
    val durationSec: Int,
) {
    val endSec: Int get() = startSec + durationSec
}

/** Positions are 1-based and come from order, not from ids — that is what `?sel=` names. */
internal fun List<ChapterUiModel>.toWebChapters(grouped: GroupedChapters?): List<WebChapter> {
    val numbers =
        grouped?.rows?.filterIsInstance<ChapterOutlineRow.ChapterRow>()?.associate { it.index to it.number }
    return mapIndexed { index, chapter ->
        WebChapter(
            position = index + 1,
            number = if (numbers == null) index + 1 else numbers[index],
            title = chapter.title,
            startSec = (chapter.startMs / MILLIS_PER_SECOND).toInt(),
            durationSec = (chapter.durationMs / MILLIS_PER_SECOND).toInt(),
        )
    }
}

private const val MILLIS_PER_SECOND = 1000
