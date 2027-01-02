package com.calypsan.listenup.web.features.nowplaying

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.playback.PlayingPart
import com.calypsan.listenup.client.presentation.player.PartEnded
import com.calypsan.listenup.client.presentation.player.PartEndedNext
import com.calypsan.listenup.client.presentation.player.PartLeft
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.features.home.HomeWords
import com.calypsan.listenup.web.features.readingorder.chaptersShort
import com.calypsan.listenup.web.features.readingorder.spokenLineOf
import kotlinx.browser.document
import org.jetbrains.compose.web.dom.H3
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

/*
 * A part of a book, say one story of a collection, that a reading order plays as an entry of its own. The player goes by
 * its name, its chapters and its length, and the book is where it is from.
 */

/** Only what belongs to [state]'s book: the two arrive one after the other, and may be a book apart for a moment. */
internal fun PlayingPartUiState.inBook(state: PlayerUiState.Loaded): PlayingPartUiState {
    val bookId = part?.bookId ?: left?.bookId
    return if (bookId?.value == state.book.id) this else PlayingPartUiState.WholeBook
}

/** How long the part is. */
internal val PlayingPart.lengthMs: Long get() = endMs - startMs

/** How far through the part the playhead is, 0..1. */
internal fun PlayingPart.fractionAt(positionMs: Long): Float =
    if (lengthMs <= 0) 0f else 1f - leftMs(positionMs).toFloat() / lengthMs

/** What is left of what plays, the part or else the book, in wall time at [speed]. */
internal fun PlayerProgress.leftAtSpeedMs(
    speed: Float,
    part: PlayingPart?,
): Long =
    when {
        part == null -> bookRemainingAtSpeedMs(speed)
        speed > 0f -> (part.leftMs(bookPositionMs) / speed).toLong()
        else -> part.leftMs(bookPositionMs)
    }

/** The words of a part in the player: en.json's `part.*`. */
internal object PlayingPartWords {
    const val PLAY_NEXT = "Play next"
    const val LISTEN_AGAIN = "Listen again"
    const val MARK_BOOK_FINISHED = "Mark the book as finished"
    const val UNDO = "Undo"
    const val TIMER_STOPPED = "Your sleep timer stopped here."
    const val SHOW_ALL_CHAPTERS = "Show all chapters"
    const val SHOW_ITS_CHAPTERS = "Show only this part"

    /** "from Winter Tales · Ch 73–89", or "Part of the book · Ch 1–5" for a part that has the book's name. */
    fun note(
        part: PlayingPart,
        bookTitle: String,
        chapters: List<PlayerChapterRow>,
    ): String =
        listOfNotNull(HomeWords.from(part.name, bookTitle), chaptersOf(part, chapters)?.let(::chaptersShort))
            .joinToString(" · ")

    /** [note], said aloud: "from Winter Tales, chapters 73 to 89". */
    fun spokenNote(
        part: PlayingPart,
        bookTitle: String,
        chapters: List<PlayerChapterRow>,
    ): String {
        val from = HomeWords.from(part.name, bookTitle)
        return chaptersOf(part, chapters)?.let { spokenLineOf(from, it) } ?: from
    }

    /** "3h 50m left in this part". */
    fun left(remainingMs: Long): String = "${shortDuration(remainingMs)} left in this part"

    /** The part's progress bar, said aloud. */
    fun progressLabel(fraction: Float): String = "Progress in this part ${(fraction * PERCENT).toInt()} percent"

    /** The title's link to the book. It begins with the name on it, so that saying the name still opens it. */
    fun goToBook(
        partName: String,
        bookTitle: String,
    ): String = "$partName. ${NowPlayingWords.goToBook(bookTitle)}"

    /** "Keep playing Winter Tales"; "the book" for a part of that name, or it would read as playing the part again. */
    fun keepPlaying(
        partName: String,
        bookTitle: String,
    ): String = if (partName == bookTitle) "Keep playing the book" else "Keep playing $bookTitle"

    /** The question over [MARK_BOOK_FINISHED]. */
    fun heardEvery(bookTitle: String): String = "You've heard every part of $bookTitle."

    /** What the question becomes once it is answered. */
    fun bookMarkedFinished(bookTitle: String): String = "$bookTitle is marked as finished."

    /** For the end of an order. */
    fun lastInOrder(orderName: String): String = "That was the last one in $orderName."

    /** What choosing a chapter outside the part does, and whether there is a way back from it. */
    fun leaves(
        partName: String,
        canComeBack: Boolean,
    ): String =
        listOfNotNull(
            "This leaves $partName.",
            "You can go back to it from the player.".takeIf { canComeBack },
        ).joinToString(" ")

    /** "Play from chapter 1: Night 1, 10:00. Leaves The Ferry.": a chapter outside the part, said aloud. */
    fun spokenLeaves(
        chapterLabel: String,
        partName: String,
    ): String = "$chapterLabel. Leaves $partName."

    /** "Back to The Ferry". */
    fun backTo(partName: String): String = "Back to $partName"

    /** "Back to The Ferry, chapter 7.": the way back, said aloud. */
    fun spokenBackTo(left: PartLeft): String {
        val chapter = left.chapterNumber?.let { ", chapter $it" }.orEmpty()
        return "${backTo(left.name)}$chapter."
    }

    /** "You finished The Ferry. Next in Winter, in order: Lucky Tom, 4 of 7.": the end of a part, said aloud. */
    fun spokenEnding(ended: PartEnded): String =
        listOfNotNull(
            "You finished ${ended.part.name}.",
            TIMER_STOPPED.takeIf { ended.isTimerUp },
            ended.next?.let(::spokenNext) ?: ended.completedOrder?.let(::lastInOrder),
        ).joinToString(" ")

    private fun spokenNext(next: PartEndedNext): String =
        "Next in ${next.orderName}: ${next.partName ?: next.bookTitle}, ${next.number} of ${next.total}."
}

/** These chapters without the ones outside [part]. */
internal fun List<PlayerChapterRow>.of(part: PlayingPart): List<PlayerChapterRow> = filter { part.holds(it.startMs) }

/** The numbers of [part]'s first and last chapter, or null when it has none, or they start again within it. */
private fun chaptersOf(
    part: PlayingPart,
    chapters: List<PlayerChapterRow>,
): ShownChapters? {
    val numbers = chapters.of(part).mapNotNull { it.number }
    val first = numbers.firstOrNull() ?: return null
    return ShownChapters(first, numbers.last()).takeIf { it.last >= it.first }
}

/** Which of the book's chapters a list shows while a part of it plays: the part's own, until the reader asks for all. */
internal class ListedChapters(
    all: List<PlayerChapterRow>,
    playing: PlayingPartUiState,
    val showsAll: Boolean,
    val toggle: () -> Unit,
) {
    private val part = playing.part

    private val ofPart = part?.let(all::of).orEmpty()

    /** Whether the part has fewer chapters than the book, so that there is something to switch between. */
    val isChoice: Boolean = ofPart.isNotEmpty() && ofPart.size < all.size

    private val isLimited = isChoice && !showsAll

    val rows: List<PlayerChapterRow> = if (isLimited) ofPart else all

    /** How long the listed chapters are together, in a book of [bookDurationMs]. */
    fun lengthMs(bookDurationMs: Long): Long = part?.lengthMs?.takeIf { isLimited } ?: bookDurationMs

    /** The part that choosing a chapter outside it leaves, while such chapters are listed. One that has ended is over. */
    private val leaves = part.takeIf { isChoice && showsAll && playing is PlayingPartUiState.Playing }

    private val leavingNote = leaves?.let { PlayingPartWords.leaves(it.name, playing.canComeBack) }

    private val opensTheRest = setOfNotNull(all.firstOrNull()?.index, ofPart.lastOrNull()?.run { index + 1 })

    /** The part's name over its first chapter, in a list with others than its own, unless the book's heading there says it. */
    fun nameOver(row: PlayerChapterRow): String? =
        leaves?.name?.takeIf { row.index == ofPart.first().index && it != row.book?.title && it != row.part?.title }

    /** Said over the chapters before the part, and over those after it: what choosing one of them does. */
    fun noteOver(row: PlayerChapterRow): String? =
        leavingNote?.takeIf { row.index in opensTheRest && row.index != ofPart.first().index }

    /** What [row] is called ([label]), and for one outside the part that playing it leaves the part. */
    fun spoken(
        row: PlayerChapterRow,
        label: String,
    ): String =
        leaves?.takeUnless { it.holds(row.startMs) }?.let { PlayingPartWords.spokenLeaves(label, it.name) } ?: label
}

/** The [ListedChapters] of a list that is on screen. Another part starts with its own chapters again. */
@Composable
internal fun rememberListedChapters(
    all: List<PlayerChapterRow>,
    playing: PlayingPartUiState,
): ListedChapters {
    var showsAll by remember(playing.part?.entryId) { mutableStateOf(false) }
    return remember(all, playing, showsAll) { ListedChapters(all, playing, showsAll) { showsAll = !showsAll } }
}

/**
 * What stands over [row] in a list with chapters outside the part: "This leaves The Ferry. You can go back to it from the
 * player." over those, and the part's name over its own.
 */
@Composable
internal fun PartNote(
    chapters: ListedChapters,
    row: PlayerChapterRow,
) {
    chapters.noteOver(row)?.let { P(attrs = { classes("np-leaves") }) { Text(it) } }
    chapters.nameOver(row)?.let { H3(attrs = { classes("np-its-chapters") }) { Text(it) } }
}

/** "Show all chapters", and once they show, "Show only this part". One button, so the focus stays on it. */
@Composable
internal fun ShowAllChaptersButton(
    chapters: ListedChapters,
    onToggled: () -> Unit = {},
) {
    if (!chapters.isChoice) return
    Button(
        kind = ButtonKind.Ghost,
        size = ButtonSize.Md,
        onClick = {
            chapters.toggle()
            onToggled()
        },
        attrs = { classes("np-all-ch") },
    ) { Text(if (chapters.showsAll) PlayingPartWords.SHOW_ITS_CHAPTERS else PlayingPartWords.SHOW_ALL_CHAPTERS) }
}

/** "Back to The Ferry", after a chapter outside it was picked. */
@Composable
internal fun BackToPartButton(
    left: PartLeft,
    onReturn: () -> Unit,
) {
    Button(
        kind = ButtonKind.Secondary,
        size = ButtonSize.Lg,
        onClick = {
            onReturn()
            focusWhatPlays()
        },
        attrs = {
            classes("np-back-part")
            attr("aria-label", PlayingPartWords.spokenBackTo(left))
        },
    ) { Text(PlayingPartWords.backTo(left.name)) }
}

/** Focus on the name of what plays, for a button that goes away once it is pressed. */
internal fun focusWhatPlays() {
    (document.querySelector(".np-title a") as? HTMLElement)?.focus()
}

private const val PERCENT = 100
