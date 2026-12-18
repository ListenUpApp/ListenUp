package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantPlayer
import com.calypsan.listenup.client.assistant.AssistantPlayerCommands
import com.calypsan.listenup.client.playback.SleepTimerMode

/**
 * The assistant functions that act on the loaded book: the sleep timer, the speed and the chapter, as
 * [AssistantPlayerCommands] carries them out for every platform's assistant, told as an Android assistant is told
 * them ([valueForAssistant]).
 */
internal class AssistantPlayerControls(
    player: AssistantPlayer,
) {
    private val commands = AssistantPlayerCommands(player)

    /** Start the sleep timer for [minutes] or until the current chapter ends ([untilEndOfChapter]). */
    suspend fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean?,
    ): SleepTimerSetting {
        val mode = commands.setSleepTimer(minutes, untilEndOfChapter).valueForAssistant()
        return SleepTimerSetting(
            minutes = (mode as? SleepTimerMode.Duration)?.minutes,
            untilEndOfChapter = mode is SleepTimerMode.EndOfChapter,
        )
    }

    /** Play the loaded book at [speed]. */
    suspend fun setPlaybackSpeed(speed: Float): PlaybackSpeed {
        val change = commands.setPlaybackSpeed(speed).valueForAssistant()
        return PlaybackSpeed(bookId = change.bookId.value, speed = change.speed)
    }

    /** Move to the start of chapter [chapterNumber], counted from 1, of the loaded book. */
    suspend fun goToChapter(chapterNumber: Int): ChapterPosition {
        val move = commands.goToChapter(chapterNumber).valueForAssistant()
        return ChapterPosition(
            bookId = move.bookId.value,
            chapterNumber = move.number,
            chapterTitle = move.chapter.title,
            chapterCount = move.chapterCount,
        )
    }
}
