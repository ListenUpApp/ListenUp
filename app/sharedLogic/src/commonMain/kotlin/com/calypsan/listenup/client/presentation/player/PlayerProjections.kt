package com.calypsan.listenup.client.presentation.player

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.TranscodeError
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.domain.chapter.toChapterOutline
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.ChapterInfo
import com.calypsan.listenup.client.playback.PlayerPhase

/** The one main button for [phase]. Pure. */
internal fun primaryControlFor(
    phase: PlayerPhase,
    isAdmin: Boolean,
): PrimaryControl =
    when (phase) {
        PlayerPhase.Playing, PlayerPhase.SleepFading -> PrimaryControl.Pause
        PlayerPhase.Paused, PlayerPhase.Restored -> PrimaryControl.Play
        PlayerPhase.Preparing, PlayerPhase.Buffering, PlayerPhase.Reconnecting -> PrimaryControl.Busy
        PlayerPhase.Finished -> PrimaryControl.ListenAgain
        is PlayerPhase.Failed -> controlFor(phase.error, isAdmin)
        is PlayerPhase.Unavailable -> controlFor(phase.reason, isAdmin)
    }

private fun controlFor(
    error: AppError,
    isAdmin: Boolean,
): PrimaryControl =
    when (error) {
        is AuthError.SessionExpired -> PrimaryControl.SignIn
        is BookError.HeldForReview -> if (isAdmin) PrimaryControl.OpenInbox else PrimaryControl.Close
        is PlaybackError.NoLongerAvailable, is TranscodeError.TranscoderUnavailable -> PrimaryControl.Close
        is PlaybackError.AutoplayBlocked -> PrimaryControl.TapToPlay
        is PlaybackError.BlockedInBackground -> PrimaryControl.Play
        else -> PrimaryControl.Retry
    }

/** Back N shows only where there is a settled position to go back from; neither stall shows it. */
internal fun showsSkipBackFor(phase: PlayerPhase): Boolean =
    phase == PlayerPhase.Playing ||
        phase == PlayerPhase.Paused ||
        phase == PlayerPhase.Restored ||
        phase == PlayerPhase.SleepFading

/**
 * The status slot. [timelineFullyDownloaded] is null before a prepare; then [bookDownloaded] (from the
 * download status) decides local vs streaming. Pure.
 */
@Suppress("LongParameterList") // every input is one of the four sources, named
internal fun audioSourceOf(
    phase: PlayerPhase,
    outputDeviceName: String?,
    timelineFullyDownloaded: Boolean?,
    anyFileTranscoded: Boolean,
    bookDownloaded: Boolean,
    isDeviceOnline: Boolean,
    isServerReachable: Boolean,
    offlineCopiesSupported: Boolean,
): AudioSource {
    val notPlayable =
        phase is PlayerPhase.Unavailable &&
            (phase.reason is BookError.HeldForReview || phase.reason is PlaybackError.NoLongerAvailable)
    val local = timelineFullyDownloaded ?: bookDownloaded
    val unreachable = !isDeviceOnline || !isServerReachable
    return when {
        notPlayable -> AudioSource.NotPlayable
        outputDeviceName != null -> AudioSource.Casting(outputDeviceName)
        local && !isDeviceOnline -> AudioSource.DownloadedOffline
        local -> AudioSource.Downloaded
        unreachable && !offlineCopiesSupported -> AudioSource.ServerUnreachable
        unreachable -> AudioSource.Offline
        anyFileTranscoded -> AudioSource.StreamingTranscoded
        else -> AudioSource.Streaming
    }
}

/** The current chapter as surfaces draw it; null [info] is a chapterless book's one whole-book chapter. */
internal fun playerChapterOf(
    info: ChapterInfo?,
    bookDurationMs: Long,
): PlayerChapter =
    info?.let { chapter ->
        PlayerChapter(
            index = chapter.index,
            number = chapter.number,
            total = chapter.totalChapters,
            title = chapter.title,
            isGenericTitle = chapter.isGenericTitle,
            isWholeBook = false,
            startMs = chapter.startMs,
            durationMs = (chapter.endMs - chapter.startMs).coerceAtLeast(0L),
        )
    } ?: PlayerChapter(
        index = 0,
        number = 1,
        total = 1,
        title = "",
        isGenericTitle = true,
        isWholeBook = true,
        startMs = 0L,
        durationMs = bookDurationMs,
    )

/** A row for each of these chapters, with the headings of the books and parts that begin there. None is current yet. */
internal fun List<Chapter>.toPlayerChapterRows(): List<PlayerChapterRow> {
    var book: ChapterOutlineRow.BookHeader? = null
    var part: ChapterOutlineRow.PartHeader? = null
    val rows = mutableListOf<PlayerChapterRow>()

    fun add(
        chapter: Chapter,
        index: Int,
        number: Int?,
    ) {
        rows +=
            PlayerChapterRow(
                index = index,
                number = number,
                title = chapter.title,
                startMs = chapter.startTime,
                durationMs = chapter.duration,
                isCurrent = false,
                book = book,
                part = part,
            )
        book = null
        part = null
    }

    toChapterOutline().forEach { row ->
        when (row) {
            is ChapterOutlineRow.BookHeader -> {
                book = row
            }

            is ChapterOutlineRow.PartHeader -> {
                part = row
                row.mergedTrack?.let { add(it.chapter, it.index, number = null) }
            }

            is ChapterOutlineRow.ChapterRow -> {
                add(row.chapter, row.index, row.number)
            }
        }
    }
    return rows
}

/** These rows with exactly the one at [index] current. */
internal fun List<PlayerChapterRow>.withCurrent(index: Int?): List<PlayerChapterRow> =
    map { it.copy(isCurrent = it.index == index) }

/** A failure the reader must act on; a refusal or a lapsed session is not one (the `States-*` boards). */
internal fun AppError.isFailureToFix(): Boolean =
    this !is PlaybackError.AutoplayBlocked &&
        this !is PlaybackError.BlockedInBackground &&
        this !is AuthError.SessionExpired
