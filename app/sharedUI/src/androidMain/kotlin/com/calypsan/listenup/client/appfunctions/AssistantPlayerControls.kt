package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.client.assistant.AssistantPlayerCommands
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.playback.SleepTimerMode

/**
 * The assistant functions that act on the book in ListenUp's player: the sleep timer, the speed and the chapter, as
 * [AssistantPlayerCommands] carries them out for every platform's assistant, told as an Android assistant is told
 * them ([valueForAssistant]). Each first asks [signIn] who is signed in, as every assistant function does, so a call
 * the listener hasn't let assistants make ([AssistantAccessGate]) touches nothing.
 */
internal class AssistantPlayerControls(
    private val commands: AssistantPlayerCommands,
    private val signIn: AssistantSignIn,
) {
    /** Start the sleep timer for [minutes] or until the current chapter ends ([untilEndOfChapter]). */
    suspend fun setSleepTimer(
        minutes: Int?,
        untilEndOfChapter: Boolean?,
    ): SleepTimerSetting {
        val _ = signIn.signedIn().valueForAssistant()
        val set = commands.setSleepTimer(minutes, untilEndOfChapter).valueForAssistant()
        return SleepTimerSetting(
            bookId = set.book.bookId.value,
            bookTitle = set.book.title,
            minutes = (set.mode as? SleepTimerMode.Duration)?.minutes,
            untilEndOfChapter = set.mode is SleepTimerMode.EndOfChapter,
        )
    }

    /** Play the loaded book at [speed]. */
    suspend fun setPlaybackSpeed(speed: Float): PlaybackSpeed {
        val _ = signIn.signedIn().valueForAssistant()
        val change = commands.setPlaybackSpeed(speed).valueForAssistant()
        return PlaybackSpeed(bookId = change.book.bookId.value, bookTitle = change.book.title, speed = change.speed)
    }

    /** Move to the start of chapter [chapterNumber]: the number shown in ListenUp, counted within the current book. */
    suspend fun goToChapter(chapterNumber: Int): ChapterPosition {
        val _ = signIn.signedIn().valueForAssistant()
        val moved = commands.goToChapter(chapterNumber).valueForAssistant()
        return ChapterPosition(
            bookId = moved.book.bookId.value,
            bookTitle = moved.book.title,
            chapterNumber = moved.chapter.number,
            chapterTitle = moved.chapter.chapter.title,
            chapterCount = moved.chapter.chapterCount,
        )
    }
}
