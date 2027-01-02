package com.calypsan.listenup.client.widget

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.view.View
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.MainActivity
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.shortcuts.ShortcutActions
import com.calypsan.listenup.client.shortcuts.playBookIntent
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What each tap on the drawn widget really sends: the picture and the tap are two things that can disagree. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class WidgetTapsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val dusk = upNextBooks.last()

    @Test
    fun theButtonPlaysOrPausesInPlace() {
        tap(listening(), "Play The Long Orbit")
        sent() shouldBe WidgetCommand.Play(orbit.bookId)
        tap(listening(isPlaying = true), "Pause The Long Orbit")
        sent() shouldBe WidgetCommand.Pause
        shadowOf(app).nextStartedActivity shouldBe null
    }

    @Test
    fun theBookOpensItsPlayerWithoutStartingIt() {
        tap(listening(), "The Long Orbit, Mara Ellison, 5h 36m left")
        val intent = opened()
        intent.action shouldBe ShortcutActions.OPEN_PLAYER
        intent.getStringExtra(ShortcutActions.EXTRA_BOOK_ID) shouldBe orbit.bookId
    }

    @Test
    fun aRowPlaysItsOwnBookAndOpensIt() {
        tap(listening(), "Play Dusk")
        val intent = opened()
        intent.action shouldBe playBookIntent(app, dusk.bookId).action
        intent.getStringExtra(ShortcutActions.EXTRA_BOOK_ID) shouldBe dusk.bookId
    }

    @Test
    fun aStoryIsNamedBeforeItsBookAndItsButtonNamesItToo() {
        val story = orbit.copy(partName = "Night Signal")
        runBlocking {
            val view = drawWidget(widgetModel(listening(story)), DpSize(350.dp, 346.dp))
            val texts =
                view
                    .descendants()
                    .filterIsInstance<TextView>()
                    .map { it.text.toString() }
                    .toList()
            texts shouldContain "Night Signal"
            texts shouldContain "from The Long Orbit"
            texts shouldNotContain "Mara Ellison"
            view.descendants().mapNotNull { it.contentDescription?.toString() }.toList() shouldContain
                "Night Signal, from The Long Orbit, 5h 36m left"
        }
        tap(listening(story), "Play Night Signal")
        sent() shouldBe WidgetCommand.Play(orbit.bookId)
        tap(listening(story, isPlaying = true), "Pause Night Signal")
    }

    @Test
    fun aRowNamesTheStoryItGoesOnWith() {
        tap(listening(upNext = [orbit.copy(partName = "Night Signal")]), "Play Night Signal")
        opened().action shouldBe ShortcutActions.PLAY_BOOK
    }

    @Test
    fun aStoryCalledTheSameAsItsBookIsAPartOfTheBook() {
        testStrings.secondLine(orbit.copy(partName = "The long orbit")) shouldBe "Part of the book"
        testStrings.secondLine(orbit) shouldBe "Mara Ellison"
    }

    @Test
    fun anEmptyWidgetOpensTheLibraryAndASignedOutOneTheApp() {
        tap(NowListening.NothingPlayed, "Start a book")
        opened().action shouldBe ShortcutActions.OPEN_LIBRARY
        tap(NowListening.SignedOut, "Sign in to ListenUp")
        opened().action shouldBe null
    }

    private fun tap(
        content: NowListening,
        label: String,
    ) = runBlocking<Unit> {
        shadowOf(app).clearBroadcastIntents()
        val view = drawWidget(widgetModel(content), DpSize(350.dp, 346.dp))
        val target: View = view.descendants().first { it.contentDescription?.toString() == label }
        // Glance may give the tap to a frame around the view it labels.
        generateSequence(target) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick() shouldBe true
    }

    private fun sent(): WidgetCommand? {
        val intent = shadowOf(app).broadcastIntents.single()
        intent.component shouldBe ComponentName(app, WidgetCommandReceiver::class.java)
        return WidgetCommand.from(intent)
    }

    private fun opened(): Intent {
        shadowOf(app).broadcastIntents.shouldBeEmpty()
        val intent = checkNotNull(shadowOf(app).nextStartedActivity)
        intent.component shouldBe ComponentName(app, MainActivity::class.java)
        return intent
    }
}
