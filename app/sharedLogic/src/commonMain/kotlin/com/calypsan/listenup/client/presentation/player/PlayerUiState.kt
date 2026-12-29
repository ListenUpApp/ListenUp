package com.calypsan.listenup.client.presentation.player

import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.SleepTimerState

/** What the player surfaces render: one value for the mini player, Now Playing and the reader strip. */
sealed interface PlayerUiState {
    /** Nothing is loaded: no mini player. */
    data object NothingLoaded : PlayerUiState

    /** A book is loaded. Never re-emitted on a position tick; ticks are [PlayerProgress]. */
    data class Loaded(
        val book: PlayerBook,
        val phase: PlayerPhase,
        /** Never null: a chapterless book is one whole-book chapter. */
        val chapter: PlayerChapter,
        val chapters: List<PlayerChapterRow>,
        val source: AudioSource,
        val settings: PlayerSettings,
        val sleepTimer: SleepTimerState,
        val primary: PrimaryControl,
        /** Whether "Back N" shows, by state. */
        val showsSkipBack: Boolean,
        /** False at the last chapter. */
        val canSkipToNextChapter: Boolean,
        /** Non-null only in [PlayerPhase.Finished]. */
        val finished: FinishedInfo?,
    ) : PlayerUiState {
        /**
         * False in a chapterless book, where previous would only jump to 0:00; true in every chapter of a
         * chaptered one, chapter 1 included, where it restarts the chapter. The same answer as
         * [com.calypsan.listenup.client.playback.ChapterNavigation.hasPrevious], read off the chapter every surface
         * already has.
         */
        val canSkipToPreviousChapter: Boolean get() = !chapter.isWholeBook

        /** How many chapters the chapter list says it has: its rows with a number. */
        val chapterCount: Int get() = chapters.count { it.number != null }

        /** The status slot's news, or null to hide it. */
        val status: SourceStatus? get() = sourceStatusOf(source)
    }
}

/** The loaded book's identity, from Room, so it is right before the prepare returns. */
data class PlayerBook(
    val id: String,
    val title: String,
    val authors: List<PlayerContributor>,
    val narrators: List<PlayerContributor>,
    val coverPath: String?,
    val coverHash: String?,
    /** Every series membership, in the book's order; empty when it is in none. Surfaces that show one read the first. */
    val series: List<PlayerSeriesRef>,
    val durationMs: Long,
    /** The first PDF document's id, for Open PDF, or null. */
    val firstPdfDocId: String?,
    /** An AI voice reads the book: the byline says so, and [narrators] is empty. */
    val narratedByAi: Boolean = false,
)

/** A person on the byline, with how many books they have in that role (the picker's counts, verify c6). */
data class PlayerContributor(
    val id: String,
    val name: String,
    val bookCount: Int,
)

/** One series membership: where Go to series goes and the book's place there ("1", "2.5"). */
data class PlayerSeriesRef(
    val id: String,
    val name: String,
    val sequenceLabel: String?,
)

/**
 * The current chapter. [number] is the one to show, 1-based, and null for a chapter shown as its part's header; [total]
 * is how many the book it is in has, so "Chapter [number] of [total]". Everything that acts goes by [index]. A chapterless
 * book is chapter 1 of 1 with [isWholeBook] true and an empty [title]; surfaces say "Whole book" there.
 */
data class PlayerChapter(
    val index: Int,
    val number: Int?,
    val total: Int,
    val title: String,
    val isGenericTitle: Boolean,
    val isWholeBook: Boolean,
    val startMs: Long,
    val durationMs: Long,
)

/**
 * One row of the chapter list. Exactly one row has [isCurrent], and it is [PlayerUiState.Loaded.chapter].
 *
 * Every chapter has a row, so a row's place in the list is its [index]. The headings stand over the row they open with:
 * a surface draws [book], then [part], then the row. A [part] with a merged track is the row itself, which then has no
 * [number] and plays that track.
 *
 * @property book the book of an omnibus that begins with this chapter, or null.
 * @property part the part that begins with this chapter, or null.
 */
data class PlayerChapterRow(
    val index: Int,
    val number: Int?,
    val title: String,
    val startMs: Long,
    val durationMs: Long,
    val isCurrent: Boolean,
    val book: ChapterOutlineRow.BookHeader? = null,
    val part: ChapterOutlineRow.PartHeader? = null,
)

/** This book's settings and the user's defaults. */
data class PlayerSettings(
    val speed: Float,
    val defaultSpeed: Float,
    val boostDb: Float,
    val defaultBoostDb: Float,
    val skipBackSec: Int,
    val skipForwardSec: Int,
    val defaultSleepMinutes: Int?,
    /**
     * When bedtime is on, the minute of the day it starts, for the sleep sheet's "turns back on tomorrow at ...";
     * null when off.
     */
    val bedtimeStartMinute: Int?,
)

/**
 * The finished state's facts. Rating is in half stars, 2..10, as ratings are stored.
 */
data class FinishedInfo(
    val finishedAtMs: Long?,
    val startedAtMs: Long?,
    val durationMs: Long,
    val yourHalfStars: Int?,
    val nextBook: NextInSeries?,
)
