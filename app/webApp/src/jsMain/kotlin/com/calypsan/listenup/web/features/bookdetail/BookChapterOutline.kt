package com.calypsan.listenup.web.features.bookdetail

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.web.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReaders
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.H3
import org.jetbrains.compose.web.dom.H4
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import kotlin.time.Duration.Companion.milliseconds

/**
 * One line of the chapter list: a chapter's row, or the heading of the book or part the rows after it sit in.
 * A flat book is nothing but [Row]s; a marked one reads them off its outline through [toChapterLines].
 */
internal sealed interface ChapterLine {
    /** What keeps this line's DOM across recompositions. */
    val key: String

    /** A chapter, carrying the [number] the reader sees. */
    data class Row(
        val chapter: ChapterUiModel,
        val number: Int,
    ) : ChapterLine {
        override val key: String get() = chapter.id
    }

    /** A Book marker: the heading one level above that book's parts. */
    data class Book(
        val title: String,
        val chapterId: String,
    ) : ChapterLine {
        override val key: String get() = "book-$chapterId"
    }

    /**
     * A part's heading; [inBook] when a [Book] heads it, so it sits a heading level below. It is a button too when
     * its opening chapter goes by its name, and that chapter then has no [Row].
     */
    data class Part(
        val header: ChapterOutlineRow.PartHeader,
        val inBook: Boolean,
    ) : ChapterLine {
        override val key: String get() = "part-${header.chapterId}"
    }
}

/**
 * These outline rows as the list draws them, each chapter row reaching its entry in [chapters] by its index in
 * the whole book (its number restarts at each Book marker, so it can't).
 */
internal fun List<ChapterOutlineRow>.toChapterLines(chapters: List<ChapterUiModel>): List<ChapterLine> {
    var inBook = false
    return mapNotNull { row ->
        when (row) {
            is ChapterOutlineRow.BookHeader -> {
                inBook = true
                ChapterLine.Book(row.title, row.chapterId)
            }

            is ChapterOutlineRow.PartHeader -> {
                ChapterLine.Part(row, inBook)
            }

            is ChapterOutlineRow.ChapterRow -> {
                chapters.getOrNull(row.index)?.let { ChapterLine.Row(it, row.number) }
            }
        }
    }
}

/** A book's heading: the level above its parts, and like them not a control. */
@Composable
internal fun BookHeading(title: String) {
    H3(attrs = { classes("bd-book") }) { Text(title) }
}

/** A part's name and its quiet summary, in a heading that is not a control: its track, if it has one, is a row. */
@Composable
internal fun PartHeading(
    header: ChapterOutlineRow.PartHeader,
    inBook: Boolean,
) {
    PartHeading(inBook = inBook, label = header.sentence()) {
        Span(attrs = { classes("bd-part-t") }) { Text(header.title) }
        PartSummary(header)
    }
}

/**
 * A part's heading over its rows: its name and a quiet "N chapters · length", which a screen reader hears spelled out.
 * When the part has a merged track the heading holds one button that plays it from its start, with a play mark after
 * the name, and [readers] on that track sit at its end.
 */
@Composable
internal fun PartDivider(
    part: ChapterLine.Part,
    canPlay: Boolean,
    onPlayFromChapter: (Long) -> Unit,
    readers: ChapterReaders?,
) {
    val header = part.header
    val merged = header.mergedTrack
    if (merged == null) {
        PartHeading(header, inBook = part.inBook)
        return
    }
    PartHeading(inBook = part.inBook, label = null) {
        Button(attrs = {
            classes("bd-part-b")
            attr("type", "button")
            attr("aria-label", header.playLabel())
            if (readers != null) attr("aria-describedby", chapterReadersId(merged.chapter.id))
            if (!canPlay) attr("disabled", "")
            onClick { onPlayFromChapter(merged.chapter.startTime) }
        }) {
            NameWithPlayMark(header.title.trim())
            PartSummary(header)
            readers?.let { ChapterReadersStack(it) }
        }
    }
    // Beside the heading, not in it: inside, the sentence would become part of its name.
    readers?.let { ChapterReadersSentence(it, chapterReadersId(merged.chapter.id)) }
}

@Composable
internal fun PartHeading(
    inBook: Boolean,
    label: String?,
    content: @Composable () -> Unit,
) {
    if (inBook) {
        H4(attrs = {
            classes("bd-part")
            label?.let { attr("aria-label", it) }
        }) { content() }
    } else {
        H3(attrs = {
            classes("bd-part")
            label?.let { attr("aria-label", it) }
        }) { content() }
    }
}

/** [name] in full, its last word and the play mark kept on one line. */
@Composable
internal fun NameWithPlayMark(name: String) {
    val lastWord = name.substringAfterLast(' ')
    Span(attrs = { classes("bd-part-t") }) {
        Text(name.removeSuffix(lastWord))
        Span(attrs = { classes("bd-part-end") }) {
            Text("$lastWord$NO_BREAK_SPACE")
            Icon(WebIcon.Play, size = PART_PLAY_MARK_SIZE)
        }
    }
}

@Composable
internal fun PartSummary(header: ChapterOutlineRow.PartHeader) {
    Span(attrs = { classes("bd-part-sub") }) {
        Text(
            listOfNotNull(header.countWords(), DurationFormatter.hoursMinutes(header.durationMs.milliseconds))
                .joinToString(" · "),
        )
    }
}

/** "Play from Part II, 3 chapters, 40 minutes", for a heading that plays its part's own track. */
internal fun ChapterOutlineRow.PartHeader.playLabel(): String = "Play from ${sentence()}"

/** "Part II, 3 chapters, 40 minutes". */
private fun ChapterOutlineRow.PartHeader.sentence(): String =
    listOfNotNull(title, countWords(), spokenDuration(durationMs)).joinToString(", ")

/** "3 chapters", or null in a part that is only its merged track. */
private fun ChapterOutlineRow.PartHeader.countWords(): String? =
    when (chapterCount) {
        0 -> null
        1 -> "1 chapter"
        else -> "$chapterCount chapters"
    }

private const val PART_PLAY_MARK_SIZE = 16

private const val NO_BREAK_SPACE = '\u00A0'
