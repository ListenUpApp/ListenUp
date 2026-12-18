package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantRequests
import com.calypsan.listenup.client.assistant.RestoredPlayer
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.SleepTimerMode

/** The player as the assistant functions act on it, over this device's one [PlayerSession]. */
internal interface AssistantPlayer {
    /** The loaded book and its chapters, once this process has restored the player ([AssistantReadiness]). */
    suspend fun restored(): RestoredPlayer

    /** Start the sleep timer in [mode]. */
    fun setSleepTimer(mode: SleepTimerMode)

    /** Play the loaded book at [speed]. */
    fun setSpeed(speed: Float)

    /** Move the loaded book's playhead to [positionMs]. */
    fun seekTo(positionMs: Long)
}

/** [AssistantPlayer] over this device's one [PlayerSession], read once [readiness] has it restored. */
internal class SessionAssistantPlayer(
    private val session: PlayerSession,
    private val readiness: AssistantReadiness,
) : AssistantPlayer {
    override suspend fun restored(): RestoredPlayer = readiness.restoredPlayer()

    override fun setSleepTimer(mode: SleepTimerMode) = session.setSleepTimer(mode)

    override fun setSpeed(speed: Float) = session.setSpeed(speed)

    override fun seekTo(positionMs: Long) = session.seekTo(positionMs)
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
    suspend fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean?,
    ): SleepTimerSetting {
        val [loadedBook, chapters] = player.restored()
        val mode =
            AssistantRequests
                .sleepTimer(
                    minutes = minutes,
                    untilEndOfChapter = untilEndOfChapter,
                    loaded = loadedBook,
                    chapters = chapters,
                ).valueForAssistant()
        player.setSleepTimer(mode)
        return SleepTimerSetting(
            minutes = (mode as? SleepTimerMode.Duration)?.minutes,
            untilEndOfChapter = mode is SleepTimerMode.EndOfChapter,
        )
    }

    /** Play the loaded book at [speed]. */
    suspend fun setPlaybackSpeed(speed: Float): PlaybackSpeed {
        val change = AssistantRequests.playbackSpeed(speed, player.restored().loadedBook).valueForAssistant()
        player.setSpeed(change.speed)
        return PlaybackSpeed(bookId = change.bookId.value, speed = change.speed)
    }

    /** Move to the start of chapter [chapterNumber], counted from 1, of the loaded book. */
    suspend fun goToChapter(chapterNumber: Int): ChapterPosition {
        val [loadedBook, chapters] = player.restored()
        val move = AssistantRequests.chapter(chapterNumber, loadedBook, chapters).valueForAssistant()
        // The chapter's own start, not its index: a restored book's chapters come from the library, not the player.
        player.seekTo(move.chapter.startTime)
        return ChapterPosition(
            bookId = move.bookId.value,
            chapterNumber = move.number,
            chapterTitle = move.chapter.title,
            chapterCount = move.chapterCount,
        )
    }
}
