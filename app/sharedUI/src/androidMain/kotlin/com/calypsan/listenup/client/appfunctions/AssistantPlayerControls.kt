package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantRequests
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.SleepTimerMode

/** What the assistant's player functions need of the [PlayerSession]: the loaded book, and three commands. */
internal interface AssistantPlayer {
    /** The loaded book, or null when nothing is loaded. */
    val loadedBook: PlayerSessionState.Loaded?

    /** The loaded book's chapters, in order. */
    val chapters: List<Chapter>

    /** Start the sleep timer in [mode]. */
    fun setSleepTimer(mode: SleepTimerMode)

    /** Play the loaded book at [speed]. */
    fun setSpeed(speed: Float)

    /** Move to the start of the chapter at [index], counted from 0. */
    fun seekToChapter(index: Int)
}

/** [AssistantPlayer] over this device's one [PlayerSession]. */
internal class SessionAssistantPlayer(
    private val session: PlayerSession,
) : AssistantPlayer {
    override val loadedBook: PlayerSessionState.Loaded? get() = session.state.value as? PlayerSessionState.Loaded
    override val chapters: List<Chapter> get() = session.chapters.value

    override fun setSleepTimer(mode: SleepTimerMode) = session.setSleepTimer(mode)

    override fun setSpeed(speed: Float) = session.setSpeed(speed)

    override fun seekToChapter(index: Int) = session.seekToChapter(index)
}

/**
 * The assistant functions that act on the loaded book: the sleep timer, the speed and the chapter. What each accepts is
 * [AssistantRequests]' to decide, the rules every platform's assistant shares; this only acts on what they accept and
 * tells the assistant why when they refuse ([valueForAssistant]).
 */
internal class AssistantPlayerControls(
    private val player: AssistantPlayer,
) {
    /** Start the sleep timer for [minutes] or until the current chapter ends ([untilEndOfChapter]). */
    fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean?,
    ): SleepTimerSetting {
        val mode =
            AssistantRequests
                .sleepTimer(minutes, untilEndOfChapter, player.loadedBook, player.chapters)
                .valueForAssistant()
        player.setSleepTimer(mode)
        return SleepTimerSetting(
            minutes = (mode as? SleepTimerMode.Duration)?.minutes,
            untilEndOfChapter = mode is SleepTimerMode.EndOfChapter,
        )
    }

    /** Play the loaded book at [speed]. */
    fun setPlaybackSpeed(speed: Float): PlaybackSpeed {
        val change = AssistantRequests.playbackSpeed(speed, player.loadedBook).valueForAssistant()
        player.setSpeed(change.speed)
        return PlaybackSpeed(bookId = change.bookId.value, speed = change.speed)
    }

    /** Move to the start of chapter [chapterNumber], counted from 1, of the loaded book. */
    fun goToChapter(chapterNumber: Int): ChapterPosition {
        val move = AssistantRequests.chapter(chapterNumber, player.loadedBook, player.chapters).valueForAssistant()
        player.seekToChapter(move.index)
        return ChapterPosition(
            bookId = move.bookId.value,
            chapterNumber = move.number,
            chapterTitle = move.chapter.title,
            chapterCount = move.chapterCount,
        )
    }
}
