package com.calypsan.listenup.client.appfunctions

import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionNotSupportedException
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.playback.PlayerSessionState
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The sleep timer, speed and chapter an assistant sets on the loaded book. Robolectric, because an assistant exception
 * carries an Android `Bundle`.
 */
@RunWith(RobolectricTestRunner::class)
class AssistantPlayerControlsTest {
    private val player = FakeAssistantPlayer()
    private val controls = AssistantPlayerControls(player)

    // The rules themselves are AssistantRequests' (AssistantRequestsTest); these pin what each answer becomes.

    @Test
    fun `a timer in minutes is started for those minutes`() {
        controls.setSleepTimer(minutes = 45, untilEndOfChapter = null) shouldBe
            SleepTimerSetting(minutes = 45, untilEndOfChapter = false)
        player.commands shouldBe ["sleep ${SleepTimerMode.Duration(45)}"]
    }

    @Test
    fun `untilEndOfChapter starts the end-of-chapter timer`() {
        controls.setSleepTimer(minutes = null, untilEndOfChapter = true) shouldBe
            SleepTimerSetting(minutes = null, untilEndOfChapter = true)
        player.commands shouldBe ["sleep ${SleepTimerMode.EndOfChapter}"]
    }

    @Test
    fun `a speed accepted is set on the loaded book`() {
        controls.setPlaybackSpeed(1.5f) shouldBe PlaybackSpeed(bookId = "b1", speed = 1.5f)
        player.commands shouldBe ["speed 1.5"]
    }

    @Test
    fun `a chapter number accepted moves to that chapter's index`() {
        controls.goToChapter(3) shouldBe
            ChapterPosition(bookId = "b1", chapterNumber = 3, chapterTitle = "Epilogue", chapterCount = 3)
        player.commands shouldBe ["chapter 2"]
    }

    @Test
    fun `a value the rules refuse is an invalid argument, and nothing is done`() {
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setSleepTimer(minutes = 0, untilEndOfChapter = null) }
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setPlaybackSpeed(Float.NaN) }
        shouldThrow<AppFunctionInvalidArgumentException> { controls.goToChapter(4) }
        player.commands.shouldBeEmpty()
    }

    @Test
    fun `a player that can't take the command right now is not supported, and nothing is done`() {
        player.loadedBook = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Restored, isEngineBound = false)
        shouldThrow<AppFunctionNotSupportedException> { controls.setPlaybackSpeed(1.5f) }

        player.chapters = []
        shouldThrow<AppFunctionNotSupportedException> { controls.goToChapter(1) }

        player.loadedBook = null
        shouldThrow<AppFunctionNotSupportedException> { controls.setSleepTimer(minutes = 30, untilEndOfChapter = null) }
        player.commands.shouldBeEmpty()
    }
}

/** The loaded book [loadedBook] with [chapters], and the commands it was given, in order. */
private class FakeAssistantPlayer : AssistantPlayer {
    override var loadedBook: PlayerSessionState.Loaded? =
        PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Playing, isEngineBound = true)
    override var chapters: List<Chapter> = [chapter("Prologue"), chapter("One"), chapter("Epilogue")]
    val commands = mutableListOf<String>()

    override fun setSleepTimer(mode: SleepTimerMode) {
        commands += "sleep $mode"
    }

    override fun setSpeed(speed: Float) {
        commands += "speed $speed"
    }

    override fun seekToChapter(index: Int) {
        commands += "chapter $index"
    }
}

private fun chapter(title: String): Chapter = Chapter(id = title, title = title, duration = 60_000L, startTime = 0L)
