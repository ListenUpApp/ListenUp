package com.calypsan.listenup.client.presentation.bookdetail

import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.chapterWindowAt
import com.calypsan.listenup.domain.BookProgress

/** Book Detail's stage for [progress]: the one rule, [BookProgress], named for what the page does with it. Pure. */
internal fun readingStage(progress: BookProgress): ReadingStage =
    when (progress) {
        BookProgress.NotStarted -> ReadingStage.NotStarted
        is BookProgress.InProgress -> ReadingStage.InProgress
        BookProgress.Finished -> ReadingStage.Finished
    }

/** Which sections the device itself knows to be absent. Readers, Ratings and Hardcover are the platform's call. */
internal data class SectionPresence(
    val hasChapters: Boolean,
)

private val notStartedOrder =
    [
        BookDetailSection.About,
        BookDetailSection.Ratings,
        BookDetailSection.Hardcover,
        BookDetailSection.Readers,
        BookDetailSection.Chapters,
        BookDetailSection.Details,
    ]

private val inProgressOrder =
    [
        BookDetailSection.Chapters,
        BookDetailSection.About,
        BookDetailSection.Readers,
        BookDetailSection.Ratings,
        BookDetailSection.Hardcover,
        BookDetailSection.Details,
    ]

private val finishedOrder =
    [
        BookDetailSection.Ratings,
        BookDetailSection.Hardcover,
        BookDetailSection.Readers,
        BookDetailSection.Chapters,
        BookDetailSection.About,
        BookDetailSection.Details,
    ]

/**
 * The sections below the action unit, in the order [stage] puts them, minus those [presence] knows are
 * absent. Pure; the ViewModel latches the answer once per visit.
 */
internal fun sectionOrderFor(
    stage: ReadingStage,
    presence: SectionPresence,
): List<BookDetailSection> {
    val order =
        when (stage) {
            ReadingStage.NotStarted -> notStartedOrder
            ReadingStage.InProgress -> inProgressOrder
            ReadingStage.Finished -> finishedOrder
        }
    return order.filter { section ->
        when (section) {
            BookDetailSection.Chapters -> presence.hasChapters

            BookDetailSection.About,
            BookDetailSection.Ratings,
            BookDetailSection.Hardcover,
            BookDetailSection.Readers,
            BookDetailSection.Details,
            -> true
        }
    }
}

/**
 * Book Detail's primary action. Disabled only for [PrimaryAction.UnavailableOffline]: the server is unreachable
 * ([showServerWarning]) and nothing of the book is on the device (![canPlay] — `canPlay` is "some audio downloaded,
 * or the server reachable").
 */
internal fun primaryActionFor(
    stage: ReadingStage,
    showServerWarning: Boolean,
    canPlay: Boolean,
): PrimaryAction =
    when {
        showServerWarning && !canPlay -> PrimaryAction.UnavailableOffline
        stage == ReadingStage.InProgress -> PrimaryAction.Resume
        stage == ReadingStage.Finished -> PrimaryAction.ListenAgain
        else -> PrimaryAction.Play
    }

/** How many chapter rows Book Detail shows collapsed. */
internal const val CHAPTER_WINDOW_SIZE = 5

/** The chapter [positionMs] sits in, or null when there are no chapters. Pure. */
internal fun currentChapterOf(
    chapters: List<Chapter>,
    positionMs: Long,
): CurrentChapter? {
    val window = chapterWindowAt(positionMs, chapters, totalDurationMs = null)
    if (window.isBeforeFirstChapter) return null
    val chapter = chapters.getOrNull(window.index) ?: return null
    return CurrentChapter(
        index = window.index,
        number = ChapterNumbers.of(chapters).numberAt(window.index),
        title = chapter.title,
        startMs = chapter.startTime,
        elapsedInChapterMs = (positionMs - chapter.startTime).coerceAtLeast(0L),
        chapterId = chapter.id,
    )
}

/**
 * The collapsed chapter list: five rows around [currentIndex] (two either side, clamped at the ends), or the first
 * five when there is no current chapter (not started, finished). Pure.
 */
internal fun <T> chapterWindow(
    rows: List<T>,
    currentIndex: Int?,
): List<T> {
    if (rows.size <= CHAPTER_WINDOW_SIZE) return rows
    val start =
        if (currentIndex == null) {
            0
        } else {
            (currentIndex - CHAPTER_WINDOW_SIZE / 2).coerceIn(0, rows.size - CHAPTER_WINDOW_SIZE)
        }
    return rows.subList(start, start + CHAPTER_WINDOW_SIZE)
}

/**
 * What Book Detail shows of a playhead at [positionMs]: the chapter, whole minutes into it, into the book and left.
 * Two playheads with the same answer draw the same page, so the live playhead only rebuilds the page when this moves.
 */
internal data class VisiblePlayhead(
    val chapterIndex: Int,
    val minutesIntoChapter: Long,
    val minutesIntoBook: Long,
    val minutesLeft: Long,
)

/** [VisiblePlayhead] at [positionMs] over [chapters]. Pure. */
internal fun visiblePlayhead(
    positionMs: Long,
    chapters: List<Chapter>,
): VisiblePlayhead {
    // The same answer as [currentChapterOf], so the key moves exactly when the current chapter does.
    val window = chapterWindowAt(positionMs, chapters, totalDurationMs = null)
    val index = if (window.isBeforeFirstChapter) -1 else window.index
    val chapterStart = chapters.getOrNull(index)?.startTime ?: 0L
    val end = chapters.lastOrNull()?.let { it.startTime + it.duration } ?: positionMs
    return VisiblePlayhead(
        chapterIndex = index,
        minutesIntoChapter = (positionMs - chapterStart) / MILLIS_PER_MINUTE,
        minutesIntoBook = positionMs / MILLIS_PER_MINUTE,
        minutesLeft = (end - positionMs).coerceAtLeast(0L) / MILLIS_PER_MINUTE,
    )
}

private const val MILLIS_PER_MINUTE = 60_000L
