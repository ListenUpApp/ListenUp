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

    // ── setSleepTimer ────────────────────────────────────────────────────────────────────────────────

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
    fun `minutes from 1 to 720 are taken, the app's own custom range`() {
        controls.setSleepTimer(minutes = 1, untilEndOfChapter = false).minutes shouldBe 1
        controls.setSleepTimer(minutes = 720, untilEndOfChapter = null).minutes shouldBe 720
    }

    @Test
    fun `minutes outside 1 to 720 are an invalid argument, not clamped, and no timer starts`() {
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setSleepTimer(minutes = 0, untilEndOfChapter = null) }
        shouldThrow<AppFunctionInvalidArgumentException> {
            controls.setSleepTimer(minutes = 721, untilEndOfChapter = null)
        }
        shouldThrow<AppFunctionInvalidArgumentException> {
            controls.setSleepTimer(minutes = -5, untilEndOfChapter = null)
        }
        player.commands.shouldBeEmpty()
    }

    @Test
    fun `both minutes and end of chapter, or neither, is an invalid argument`() {
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setSleepTimer(minutes = 30, untilEndOfChapter = true) }
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setSleepTimer(minutes = null, untilEndOfChapter = null) }
        shouldThrow<AppFunctionInvalidArgumentException> {
            controls.setSleepTimer(minutes = null, untilEndOfChapter = false)
        }
        player.commands.shouldBeEmpty()
    }

    @Test
    fun `with nothing loaded there is no timer to set, and that is said`() {
        player.loadedBook = null

        shouldThrow<AppFunctionNotSupportedException> { controls.setSleepTimer(minutes = 30, untilEndOfChapter = null) }
        player.commands.shouldBeEmpty()
    }

    // ── setPlaybackSpeed ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a speed in range is set on the loaded book`() {
        controls.setPlaybackSpeed(1.5f) shouldBe PlaybackSpeed(bookId = "b1", speed = 1.5f)
        player.commands shouldBe ["speed 1.5"]
    }

    @Test
    fun `the range's ends, 0_5 and 3_0, are taken`() {
        controls.setPlaybackSpeed(0.5f).speed shouldBe 0.5f
        controls.setPlaybackSpeed(3.0f).speed shouldBe 3.0f
    }

    @Test
    fun `a speed outside 0_5 to 3_0, or not a number, is an invalid argument, never clamped`() {
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setPlaybackSpeed(0.49f) }
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setPlaybackSpeed(4f) }
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setPlaybackSpeed(0f) }
        shouldThrow<AppFunctionInvalidArgumentException> { controls.setPlaybackSpeed(Float.NaN) }
        player.commands.shouldBeEmpty()
    }

    @Test
    fun `with nothing loaded, or a book not started since ListenUp opened, the speed can't change, and that is said`() {
        player.loadedBook = PlayerSessionState.Loaded(BookId("b1"), PlayerPhase.Restored, isEngineBound = false)
        shouldThrow<AppFunctionNotSupportedException> { controls.setPlaybackSpeed(1.5f) }

        player.loadedBook = null
        shouldThrow<AppFunctionNotSupportedException> { controls.setPlaybackSpeed(1.5f) }
        player.commands.shouldBeEmpty()
    }

    // ── goToChapter ──────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `chapter numbers count from 1, so chapter 1 is the first`() {
        controls.goToChapter(1) shouldBe
            ChapterPosition(bookId = "b1", chapterNumber = 1, chapterTitle = "Prologue", chapterCount = 3)
        player.commands shouldBe ["chapter 0"]
    }

    @Test
    fun `the last chapter is the chapter count`() {
        controls.goToChapter(3).chapterTitle shouldBe "Epilogue"
        player.commands shouldBe ["chapter 2"]
    }

    @Test
    fun `a chapter number below 1 or past the last is an invalid argument and nothing moves`() {
        shouldThrow<AppFunctionInvalidArgumentException> { controls.goToChapter(0) }
        shouldThrow<AppFunctionInvalidArgumentException> { controls.goToChapter(4) }
        shouldThrow<AppFunctionInvalidArgumentException> { controls.goToChapter(-1) }
        player.commands.shouldBeEmpty()
    }

    @Test
    fun `a book with no chapters, or nothing loaded, has no chapter to go to, and that is said`() {
        player.chapters = []
        shouldThrow<AppFunctionNotSupportedException> { controls.goToChapter(1) }

        player.loadedBook = null
        shouldThrow<AppFunctionNotSupportedException> { controls.goToChapter(1) }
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
