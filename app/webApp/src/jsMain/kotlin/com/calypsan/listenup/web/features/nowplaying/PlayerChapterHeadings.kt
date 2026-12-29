package com.calypsan.listenup.web.features.nowplaying

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.web.features.bookdetail.BookHeading
import com.calypsan.listenup.web.features.bookdetail.NameWithPlayMark
import com.calypsan.listenup.web.features.bookdetail.PartHeading
import com.calypsan.listenup.web.features.bookdetail.PartSummary
import com.calypsan.listenup.web.features.bookdetail.playLabel
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * [row], the chapter's own button, under the headings of the book and the part that begin with it: the book page's
 * headings, in the player's lists. A part whose opening chapter goes by its name is that button, inside the heading.
 *
 * @param inBook whether the audiobook holds several books, which puts its parts a heading level below them.
 */
@Composable
internal fun UnderHeadings(
    chapter: PlayerChapterRow,
    inBook: Boolean,
    row: @Composable () -> Unit,
) {
    chapter.book?.let { BookHeading(it.title) }
    val part = chapter.part
    when {
        part == null -> {
            row()
        }

        part.mergedTrack == null -> {
            PartHeading(part, inBook)
            row()
        }

        else -> {
            PartHeading(inBook = inBook, label = null) { row() }
        }
    }
}

/** The part whose heading [this] chapter's row is, or null for a row with a number of its own. */
internal fun PlayerChapterRow.partItHeads(): ChapterOutlineRow.PartHeader? = part?.takeIf { it.mergedTrack != null }

/** A row's name in its button: the chapter's title, or its part's words with [now] under them while it plays. */
@Composable
internal fun PartWords(
    part: ChapterOutlineRow.PartHeader,
    now: (@Composable () -> Unit)?,
) {
    if (now == null) {
        NameWithPlayMark(part.title.trim())
    } else {
        Span(attrs = { classes("bd-part-t") }) { Text(part.title) }
    }
    PartSummary(part)
    now?.invoke()
}
