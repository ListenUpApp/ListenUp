package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.domain.FinishedPolicy
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val CREDITS_START = checkNotNull(FinishedPolicy.creditsStartMs(TALES_MS))

/** Longer than any seek, load or report of these tests is off by. */
private const val NEAR_MS = 1_500L

/** What can sound: the book itself or one of its two stories, the second of which runs into the end credits. */
private enum class Sound(
    val entryId: ReadingOrderEntryId?,
    val startMs: Long,
    val endMs: Long,
) {
    Book(null, 0, TALES_MS),
    FirstStory(firstStory, STORY_STARTS, STORY_ENDS),
    LastStory(lastStory, STORY_ENDS, TALES_MS),
}

private enum class Where { Inside, InTheCredits, AtItsEnd }

private enum class Choice { TheBook, AnotherPart, TheSamePart, AChapterOutsideThePart }

private enum class Load { Succeeds, Fails, IsCalledOff, IsCalledOffAtThePlayer }

private enum class PlayFrom { TheApp, AHeadset }

/** The player has [held] at [where], and the listener picks [choice]. If that takes a load, it ends as [load] says. */
private data class Case(
    val isFinished: Boolean,
    val held: Sound,
    val where: Where,
    val isPlaying: Boolean,
    val choice: Choice,
    val load: Load,
    val playFrom: PlayFrom,
) {
    val chosen: Sound
        get() =
            when (choice) {
                Choice.TheBook, Choice.AChapterOutsideThePart -> Sound.Book
                Choice.TheSamePart -> held
                Choice.AnotherPart -> if (held == Sound.FirstStory) Sound.LastStory else Sound.FirstStory
            }

    val isPossible: Boolean
        get() =
            (where != Where.InTheCredits || held != Sound.FirstStory) &&
                (where != Where.AtItsEnd || !isPlaying) &&
                (held != Sound.Book || (choice != Choice.TheSamePart && choice != Choice.AChapterOutsideThePart)) &&
                // A headset's Play of a whole book that has ended is the player's own business.
                (held != Sound.Book || where != Where.AtItsEnd || load == Load.Succeeds || playFrom == PlayFrom.TheApp)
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
                                    add(Case(isFinished, held, where, isPlaying, choice, load, playFrom))
                                }
                            }
                        }
                    }
                }
            }
        }
    }.filter { it.isPossible }

/** What came out of the player from [fromMs] to [toMs], and what the app said it was. */
private data class Heard(
    val shownAs: Sound,
    val fromMs: Long,
    val toMs: Long,
)

/**
 * What the listener chose and what the player has can disagree: the choice is still loading, or its load came to
 * nothing, and a headset plays what is there. Each case is played through and what came out of the player is written
 * down, beside what the app said it was. Whatever the combination, that record and what is saved agree:
 * - the app names what sounds, and the player's own end is the end of that;
 * - a book is finished only when it was itself played to its end, and a finish goes only with a new listen of the book;
 * - the saved place is where the record ends, in what the record ends with.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChoiceAndAudioDisagreeTest :
    FunSpec({
        cases.groupBy { [it.held, it.where, it.choice] }.forEach { [group, ofGroup] ->
            test("${group.joinToString()}: what is heard, shown and saved agree") {
                runTest {
                    val db = createInMemoryTestDatabase(StandardTestDispatcher(testScheduler))
                    try {
                        seedBooks(db)
                        withRig(db, serviceSaves = true) {
                            startService()
                            bothStories()
                            chaptersOfTales()
                            ofGroup.mapNotNull { case -> brokenRule(case) }.joinToString("\n") shouldBe ""
                        }
                    } finally {
                        db.close()
                    }
                }
            }
        }
    })

/** Plays [case] through from an empty player, and answers what went wrong, if anything did. */
private suspend fun JumpRig.brokenRule(case: Case): String? =
    try {
        Listener(this, case).plays()
        null
    } catch (e: AssertionError) {
        "$case: ${e.message.orEmpty()}"
    } finally {
        session.session.closeBook()
        testScope.testScheduler.runCurrent()
        db.playbackPositionDao().deleteAll()
        db.pendingOperationV2Dao().deleteAll()
        testScope.testScheduler.runCurrent()
    }

@OptIn(ExperimentalCoroutinesApi::class)
private class Listener(
    private val rig: JumpRig,
    private val case: Case,
) {
    private val record = mutableListOf<Heard>()
    private val last get() = record.last()
    private val isPlaying get() = rig.player.state.value == PlaybackState.Playing
    private val shown: Sound
        get() {
            val entryId =
                rig.session.session.playingPart.value
                    ?.entryId
            return Sound.entries.single { it.entryId == entryId }
        }

    suspend fun plays() {
        if (case.isFinished) rig.finishTales()
        hearsFirst()
        chooses()
        if (!isPlaying) playsAgain()
        withClue("plays") { isPlaying shouldBe true }
        listens(((shown.endMs - rig.player.positionMs.value) / 2))
        rig.headsetPauses()
        whatIsSavedIsOnRecord()
        rig.headsetPlays()
        listensToTheEnd()
        whatIsSavedIsOnRecord()
    }

    private suspend fun hearsFirst() {
        val held = case.held
        val toMs = if (case.where == Where.Inside) held.startMs + 30 * MIN else held.endMs - 20_000
        if (held.entryId == null) rig.playing(tales, held.startMs) else rig.hears(held.entryId, to = held.startMs)
        rig.settle()
        listens(toMs - held.startMs)
        when {
            case.where == Where.AtItsEnd -> listensToTheEnd()
            !case.isPlaying -> rig.pause()
        }
    }

    private suspend fun chooses() {
        when (case.load) {
            Load.Succeeds -> Unit
            Load.Fails -> rig.server.fails = true
            Load.IsCalledOff -> rig.server.hold()
            Load.IsCalledOffAtThePlayer -> rig.playerIsReached = CompletableDeferred()
        }
        val player = rig.session.session
        when (case.choice) {
            Choice.TheBook -> player.playBook(tales, null)
            Choice.AnotherPart, Choice.TheSamePart -> player.partPlay.play(rig.onRecord(checkNotNull(case.chosen.entryId)))
            Choice.AChapterOutsideThePart -> player.seekToChapter(if (case.held == Sound.FirstStory) 2 else 1)
        }
        rig.settle()
        if (case.load == Load.IsCalledOff || case.load == Load.IsCalledOffAtThePlayer) player.pause()
        rig.testScope.runCurrent()
        rig.server.release()
        rig.server.fails = false
        rig.playerIsReached = null
        rig.testScope.runCurrent()
        if (isPlaying) startsWhatWasChosen()
    }

    private fun playsAgain() {
        // An app that follows the player has what was chosen, and so has the player.
        val hasTheChoice = rig.session.loaded.isEngineBound
        if (case.playFrom == PlayFrom.TheApp) {
            rig.session.session.playPause()
            rig.testScope.runCurrent()
            startsWhatWasChosen()
        } else {
            rig.headsetPlays()
            if (hasTheChoice) startsWhatWasChosen() else goesOnWithWhatWasThere()
        }
    }

    private fun startsWhatWasChosen() {
        withClue("what starts") { shown shouldBe case.chosen }
        val startsAt = rig.player.positionMs.value
        val isWhereItWas = isNear(startsAt, last.toMs) || isNear(startsAt, CREDITS_START)
        val isFromItsStart = isNear(startsAt, case.chosen.startMs)
        withClue("$startsAt is where ${case.chosen} starts") {
            when (case.choice) {
                Choice.AChapterOutsideThePart -> startsAt shouldBeIn [STORY_STARTS, STORY_ENDS]
                Choice.TheSamePart -> (if (case.where == Where.AtItsEnd) isFromItsStart else isWhereItWas) shouldBe true
                Choice.TheBook, Choice.AnotherPart -> (isWhereItWas || isFromItsStart || startsAt == last.shownAs.startMs) shouldBe true
            }
        }
    }

    private fun goesOnWithWhatWasThere() {
        withClue("what goes on") { shown shouldBe last.shownAs }
        val from = if (case.where == Where.AtItsEnd) last.shownAs.startMs else last.toMs
        val at = rig.player.positionMs.value
        withClue("$at is where it goes on after $record") { isNear(at, from) shouldBe true }
    }

    /** The audio runs on for [ms] and goes on record, up to where the player is stopped, if it is. */
    private fun listens(ms: Long) {
        val fromMs = rig.player.positionMs.value
        // A choice of what the player has already is no other name, so the failure of its load stays on the screen.
        val isTheSame = case.chosen == case.held
        withClue("the app follows the player") { (rig.session.loaded.isEngineBound || isTheSame) shouldBe true }
        withClue("the player's own end is that of what is shown") { rig.soundsAs?.entryId shouldBe shown.entryId }
        rig.heard(ms)
        record += Heard(shown, fromMs, rig.player.positionMs.value)
    }

    /** The audio runs on: whatever should stop it must do so by itself. */
    private fun listensToTheEnd() {
        if (isPlaying) listens(minOf(shown.endMs + 40, TALES_MS) - rig.player.positionMs.value)
        if (isPlaying && shown == Sound.Book) rig.player.emitState(PlaybackState.Ended)
        rig.testScope.runCurrent()
        withClue("the end of ${last.shownAs}") { isNear(rig.player.positionMs.value, last.shownAs.endMs) shouldBe true }
    }

    private suspend fun whatIsSavedIsOnRecord() {
        withClue("plays after the end, or a pause") {
            isPlaying shouldBe false
            rig.tracker.isListeningTo(tales) shouldBe false
        }
        val saved = rig.place(tales)
        withClue("the part of the saved place, after $record") { saved.readingOrderEntryId shouldBe last.shownAs.entryId?.value }
        withClue("the saved place ${saved.positionMs}, after $record") {
            val places =
                when {
                    last.shownAs == Sound.Book && last.toMs >= CREDITS_START -> [last.toMs, TALES_MS]

                    // A place in the credits would be read as the end of the book.
                    last.toMs >= CREDITS_START -> [CREDITS_START, last.shownAs.startMs]

                    else -> [last.toMs]
                }
            places.any { isNear(it, saved.positionMs) } shouldBe true
        }
        val ownListens = record.filter { it.shownAs == Sound.Book }
        val isHeardOut = ownListens.lastOrNull()?.let { it.toMs >= CREDITS_START } == true
        val startsAnew = ownListens.any { it.fromMs < CREDITS_START }
        // Preparing a finished book as itself begins its new listen, also when the player never gets it.
        val wasOnItsWay = case.load == Load.IsCalledOffAtThePlayer && case.chosen == Sound.Book
        if (!wasOnItsWay || isHeardOut) {
            withClue("finished, after $record") { saved.isFinished shouldBe (isHeardOut || (case.isFinished && !startsAnew)) }
        }
    }

    private fun isNear(
        oneMs: Long,
        otherMs: Long,
    ) = oneMs in otherMs - NEAR_MS..otherMs + NEAR_MS
}
