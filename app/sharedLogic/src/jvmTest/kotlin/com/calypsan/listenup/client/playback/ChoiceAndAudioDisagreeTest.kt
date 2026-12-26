package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.domain.FinishedPolicy
import io.kotest.assertions.fail
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val CREDITS_START = checkNotNull(FinishedPolicy.creditsStartMs(TALES_MS))

/** What can sound: the book itself or one of its two stories, the second of which runs into the end credits. */
private enum class Sound(
    val startMs: Long,
    val endMs: Long,
) {
    Book(0, TALES_MS),
    FirstStory(STORY_STARTS, STORY_ENDS),
    LastStory(STORY_ENDS, TALES_MS),
    ;

    val isPart get() = this != Book
    val entryId get() = if (this == FirstStory) firstStory else lastStory
}

private enum class Where { Inside, InTheCredits, AtItsEnd }

private enum class Choice { TheBook, AnotherPart, TheSamePart, AChapterOutsideThePart }

private enum class Load { Succeeds, Fails, IsCalledOff, IsCalledOffAtThePlayer }

private enum class PlayFrom { TheApp, AHeadset }

private enum class Until { APause, TheEnd }

/** The player has [held] at [where], and the listener picks [choice], whose [load] may come to nothing. */
private data class Case(
    val isFinished: Boolean,
    val held: Sound,
    val where: Where,
    val isPlaying: Boolean,
    val choice: Choice,
    val load: Load,
    val playFrom: PlayFrom,
    val until: Until,
) {
    val chosen: Sound
        get() =
            when (choice) {
                Choice.TheBook, Choice.AChapterOutsideThePart -> Sound.Book
                Choice.TheSamePart -> held
                Choice.AnotherPart -> if (held == Sound.FirstStory) Sound.LastStory else Sound.FirstStory
            }

    /** Whether the player goes on with what it has, so that there is no load to come to anything. */
    private val needsNoLoad: Boolean
        get() =
            where != Where.AtItsEnd &&
                when (choice) {
                    Choice.TheSamePart, Choice.AChapterOutsideThePart -> true
                    Choice.TheBook -> if (held.isPart) where == Where.Inside && isPlaying else where == Where.Inside || isPlaying
                    Choice.AnotherPart -> false
                }

    val isPossible: Boolean
        get() =
            (load == Load.Succeeds || !needsNoLoad) &&
                (where != Where.InTheCredits || held != Sound.FirstStory) &&
                (where != Where.AtItsEnd || !isPlaying) &&
                (held.isPart || (choice != Choice.TheSamePart && choice != Choice.AChapterOutsideThePart))
}

private val cases: List<Case> =
    buildList {
        for (isFinished in [false, true]) {
            for (held in Sound.entries) {
                for (where in Where.entries) {
                    for (isPlaying in [false, true]) {
                        for (choice in Choice.entries) {
                            for (load in Load.entries) {
                                for (playFrom in PlayFrom.entries) {
                                    for (until in Until.entries) {
                                        add(Case(isFinished, held, where, isPlaying, choice, load, playFrom, until))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }.filter { it.isPossible }

/**
 * What the listener chose and what the player has can disagree: the choice is still loading, or its load came to
 * nothing, and a headset plays what is there. Whatever the combination, four things hold:
 * - a book is finished only when it was itself played to its end;
 * - a part never plays past its end;
 * - a finish is cleared only by a new listen of the book itself;
 * - a restart finds a place the listener was at, or the start of the part or the book that ended.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChoiceAndAudioDisagreeTest :
    FunSpec({
        cases.groupBy { [it.held, it.where, it.choice] }.forEach { [group, ofGroup] ->
            test("${group.joinToString()}: the finish, the end and the place are kept") {
                runTest {
                    val db = createInMemoryTestDatabase(StandardTestDispatcher(testScheduler))
                    try {
                        seedBooks(db)
                        ofGroup.mapNotNull { case -> brokenRule(db, case) }.joinToString("\n") shouldBe ""
                    } finally {
                        db.close()
                    }
                }
            }
        }
    })

/** Plays [case] through, a restart included, and answers what went wrong, if anything did. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun TestScope.brokenRule(
    db: ListenUpDatabase,
    case: Case,
): String? =
    try {
        db.playbackPositionDao().deleteAll()
        db.pendingOperationV2Dao().deleteAll()
        lateinit var listener: Listener
        withRig(db, serviceSaves = true) {
            startService()
            bothStories()
            chaptersOfTales()
            if (case.isFinished) finishTales()
            listener = Listener(this, case.isFinished)
            listener.plays(case)
            withClue("finished") { place(tales).isFinished shouldBe listener.hasFinished }
        }
        withRig(db) {
            session.session.playBook(tales, null)
            testScope.runCurrent()
            withClue("a restart") { player.positionMs.value shouldBeIn listener.placesToGoOnFrom() }
        }
        null
    } catch (e: AssertionError) {
        "$case: ${e.message.orEmpty()}"
    }

/** Someone who listens to [rig], and what they themselves would say of the book. */
@OptIn(ExperimentalCoroutinesApi::class)
private class Listener(
    private val rig: JumpRig,
    var hasFinished: Boolean,
) {
    private var sound = Sound.Book
    private var positionMs = 0L
    private var hasEnded = false

    /** Where Play in the app goes on with what was chosen. */
    private var goesOnFrom: List<Long> = []

    suspend fun plays(case: Case) {
        hearsFirst(case)
        chooses(case)
        playsAgain(case)
        listensOn(case.until)
    }

    /** After a restart the book is opened: from here, or from the start of what ended. */
    fun placesToGoOnFrom(): List<Long> =
        buildList {
            if (hasFinished) add(0L)
            when {
                hasEnded && sound.endMs == TALES_MS -> add(sound.startMs)

                // Another device would take a place in the credits for the end, so the last one before them is kept.
                positionMs >= CREDITS_START -> addAll([CREDITS_START - 1_000, positionMs])

                else -> add(positionMs)
            }
        }

    private suspend fun hearsFirst(case: Case) {
        val toMs =
            when (case.where) {
                Where.Inside -> case.held.startMs + 30 * MIN
                Where.InTheCredits -> TALES_MS - 20_000
                Where.AtItsEnd -> case.held.endMs - 20_000
            }
        if (case.held.isPart) rig.hears(case.held.entryId, to = toMs) else rig.playing(tales, toMs)
        starts(case.held, fromMs = case.held.startMs)
        positionMs = toMs
        when {
            case.where == Where.AtItsEnd -> listensOn(Until.TheEnd)
            !case.isPlaying -> pauses()
        }
    }

    private suspend fun chooses(case: Case) {
        if (case.isPlaying && sound == Sound.Book && case.choice == Choice.AnotherPart) isSilenced()
        val chapterMs = if (sound == Sound.FirstStory) STORY_ENDS else STORY_STARTS
        goesOnFrom =
            when (case.choice) {
                Choice.TheBook -> placesToGoOnFrom()

                Choice.TheSamePart -> if (hasEnded) [sound.startMs] else placesToGoOnFrom()

                // Where the book was left counts as a place in the part, when it is one.
                Choice.AnotherPart -> [positionMs.takeIf { it in case.chosen.startMs..<case.chosen.endMs } ?: case.chosen.startMs]

                Choice.AChapterOutsideThePart -> [chapterMs]
            }
        when (case.load) {
            Load.Succeeds -> Unit
            Load.Fails -> rig.server.fails = true
            Load.IsCalledOff -> rig.server.hold()
            Load.IsCalledOffAtThePlayer -> rig.playerIsReached = CompletableDeferred()
        }
        when (case.choice) {
            Choice.TheBook -> {
                rig.session.session.playBook(tales, null)
            }

            Choice.AnotherPart, Choice.TheSamePart -> {
                rig.session.session.partPlay
                    .play(rig.onRecord(case.chosen.entryId))
            }

            Choice.AChapterOutsideThePart -> {
                rig.session.session.seekToChapter(if (sound == Sound.FirstStory) 2 else 1)
            }
        }
        rig.settle()
        if (case.load == Load.IsCalledOff || case.load == Load.IsCalledOffAtThePlayer) rig.session.session.pause()
        rig.testScope.runCurrent()
        rig.server.release()
        rig.server.fails = false
        rig.playerIsReached = null
        rig.testScope.runCurrent()
        if (rig.session.loaded.isEngineBound) {
            if (rig.manager.playing.value) startsChosen(case)
        } else if (case.load == Load.IsCalledOffAtThePlayer && case.chosen == Sound.Book) {
            // Preparing a finished book as itself begins the new listen, before the player has it.
            hasFinished = false
        }
    }

    private fun playsAgain(case: Case) {
        val isBound = rig.session.loaded.isEngineBound
        when {
            case.playFrom == PlayFrom.TheApp -> {
                if (rig.manager.playing.value) return
                rig.session.session.playPause()
                rig.testScope.runCurrent()
                startsChosen(case)
            }

            isBound -> {
                if (rig.manager.playing.value) pauses()
                rig.player.play()
                rig.testScope.runCurrent()
                startsChosen(case)
            }

            else -> {
                // The app no longer watches the player, so only the service hears of this.
                val isLeftForTheBook = case.chosen == Sound.Book && !(sound == Sound.LastStory && positionMs > CREDITS_START)
                starts(if (isLeftForTheBook) Sound.Book else sound, fromMs = positionMs)
                rig.tracker.onPlaybackStarted(tales, positionMs, speed = 1f, durationMs = TALES_MS)
                rig.testScope.runCurrent()
            }
        }
    }

    private fun startsChosen(case: Case) {
        val fromMs = rig.player.positionMs.value
        withClue("the start") { fromMs shouldBeIn goesOnFrom }
        starts(case.chosen, fromMs)
    }

    private fun starts(
        what: Sound,
        fromMs: Long,
    ) {
        sound = what
        positionMs = fromMs
        hasEnded = false
        if (what == Sound.Book && fromMs < CREDITS_START) hasFinished = false
    }

    private fun listensOn(until: Until) {
        val leftMs = sound.endMs - positionMs
        if (until == Until.APause && leftMs > 1_000) hears(leftMs / 2) else hearsTheEnd()
    }

    private fun hears(ms: Long) {
        positionMs += ms
        if (rig.session.loaded.isEngineBound) {
            rig.heard(ms)
        } else {
            rig.tracker.onPositionUpdate(tales, positionMs, speed = 1f)
        }
        pauses()
    }

    private fun pauses() {
        if (rig.session.loaded.isEngineBound) {
            rig.pause()
        } else {
            rig.tracker.onPlaybackPaused(tales, positionMs, speed = 1f, durationMs = TALES_MS)
            rig.testScope.runCurrent()
        }
        isSilenced()
    }

    /** A book left in its end credits is finished: what is left is not the story. */
    private fun isSilenced() {
        if (sound == Sound.Book && positionMs >= CREDITS_START) {
            hasFinished = true
            hasEnded = true
        }
    }

    /** The audio runs on: whatever should stop it must do so by itself. */
    private fun hearsTheEnd() {
        if (rig.session.loaded.isEngineBound) {
            rig.heard((sound.endMs + 40 - positionMs).coerceAtMost(TALES_MS - positionMs))
            if (rig.manager.playing.value && sound == Sound.Book) rig.player.emitState(PlaybackState.Ended)
            rig.testScope.runCurrent()
            positionMs = rig.player.positionMs.value
        } else {
            // Android stops the player at the end of the part that sounds. The book ends with its audio.
            val stopMs =
                rig.tracker.parts
                    .soundingAs(tales)
                    ?.stopMs
            positionMs = maxOf(positionMs, stopMs ?: TALES_MS)
            if (stopMs != null) {
                rig.tracker.onPlaybackPaused(tales, positionMs, speed = 1f, durationMs = TALES_MS)
            } else {
                val _ = rig.tracker.onBookFinished(tales, positionMs, TALES_MS)
            }
            rig.testScope.runCurrent()
        }
        if (rig.manager.playing.value || rig.tracker.isListeningTo(tales)) fail("$sound plays past its end")
        withClue("the end of $sound") { positionMs shouldBeIn (sound.endMs - 1..sound.endMs + 40).toList() }
        hasEnded = true
        if (sound == Sound.Book) hasFinished = true
    }
}
