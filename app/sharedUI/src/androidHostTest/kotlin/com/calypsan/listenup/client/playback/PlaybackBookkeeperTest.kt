package com.calypsan.listenup.client.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.playback.TimelineFileInput
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

private val BOOK = BookId("b1")
private val DURATION_MS = 120.minutes.inWholeMilliseconds
private val SAVED_PLACE_MS = 10.minutes.inWholeMilliseconds
private val LATER_PLACE_MS = 11.minutes.inWholeMilliseconds
private val IN_END_CREDITS_MS = DURATION_MS - 10.seconds.inWholeMilliseconds
private val ONE_TICK = 10.seconds

/**
 * A resume from the notification, a headset or the car after the process died can sound before the app knows which
 * book it is, so its play reaches nobody. What the real [PlaybackBookkeeper] and [ProgressTracker] then save.
 */
@RunWith(RobolectricTestRunner::class)
class PlaybackBookkeeperTest {
    @Test
    fun `a teardown before the first tick saves the place of a book that was playing before it was known`() =
        withRig {
            playsBeforeTheBookIsKnown()
            playerPositionMs = LATER_PLACE_MS

            bookkeeper.saveCurrentPositionBlocking()

            positions.row.positionMs shouldBe LATER_PLACE_MS
            positions.row.lastPlayedAtMs shouldBe NOW
        }

    @Test
    fun `a teardown after the first tick saves the place of a book that was playing before it was known`() =
        withRig {
            playsBeforeTheBookIsKnown()
            test.advanceTimeBy(ONE_TICK + 1.seconds)
            playerPositionMs = LATER_PLACE_MS

            bookkeeper.saveCurrentPositionBlocking()

            positions.row.positionMs shouldBe LATER_PLACE_MS
        }

    @Test
    fun `a teardown that has just paused the player still saves the place it was playing at`() =
        withRig {
            playsBeforeTheBookIsKnown()
            playerPositionMs = LATER_PLACE_MS

            // A swiped-away app: the player is told to pause, and reports it only after the save.
            isPlayerPlaying = false
            bookkeeper.saveCurrentPositionBlocking()

            positions.row.positionMs shouldBe LATER_PLACE_MS
        }

    @Test
    fun `the end of a part is looked for four times a second, but only while there is sound`() =
        withRig {
            plays()
            test.advanceTimeBy(1.seconds + 1.milliseconds)
            partEndChecks shouldBe 4

            isPlayerPlaying = false
            test.advanceTimeBy(1.seconds)
            partEndChecks shouldBe 4
        }

    @Test
    fun `a part that has ended is kept ready as long as a book that has`() =
        withRig {
            playingPart = part(startMs = 0, endMs = LATER_PLACE_MS)
            plays()
            playerPositionMs = LATER_PLACE_MS
            pauses()

            test.advanceTimeBy(PlaybackBookkeeper.IDLE_TIMEOUT_LONG - 1.minutes)
            idleStops shouldBe 0
            test.advanceTimeBy(2.minutes)
            idleStops shouldBe 1
        }

    @Test
    fun `a part whose file ran out short of the length the book gives it is kept at its end`() =
        withRig {
            val first = part(startMs = 0, endMs = LATER_PLACE_MS).copy(bookId = BOOK)
            playingPart = first
            timeline.value = twoFiles(firstMs = LATER_PLACE_MS)
            plays()
            fileMs = LATER_PLACE_MS - 50
            playerPositionMs = fileMs - 1
            pauses()

            positions.row.positionMs shouldBe first.stopMs
        }

    @Test
    fun `a part paused on a cast device and moved to its end is there`() =
        withRig {
            val first = part(startMs = 0, endMs = LATER_PLACE_MS)
            playingPart = first
            castsTo()
            plays(cast)
            isPlayWanted = false
            soundStops(Player.STATE_READY, cast)

            jumpsOnCast(toMs = LATER_PLACE_MS)

            movedAtRestTo shouldBe [first.stopMs]
            shownPositionMs shouldBe first.stopMs
        }

    @Test
    fun `a part paused on the way is let go of like any pause`() =
        withRig {
            playingPart = part(startMs = 0, endMs = LATER_PLACE_MS)
            plays()
            pauses()

            test.advanceTimeBy(PlaybackBookkeeper.IDLE_TIMEOUT_SHORT + 1.minutes)
            idleStops shouldBe 1
        }

    @Test
    fun `a finished book playing before it was known is a re-listen from the first tick`() =
        withRig(isFinished = true) {
            playsBeforeTheBookIsKnown()

            test.advanceTimeBy(ONE_TICK + 1.seconds)

            positions.row.isFinished shouldBe false
            positions.row.positionMs shouldBe SAVED_PLACE_MS
        }

    @Test
    fun `a finished book playing before it was known is a re-listen when the teardown comes before the first tick`() =
        withRig(isFinished = true) {
            playsBeforeTheBookIsKnown()
            playerPositionMs = LATER_PLACE_MS

            bookkeeper.saveCurrentPositionBlocking()

            positions.row.isFinished shouldBe false
            positions.row.positionMs shouldBe LATER_PLACE_MS
        }

    @Test
    fun `a book marked finished while it plays stays finished however often it waits for audio`() =
        withRig {
            plays()
            positions.markFinished()

            repeat(2) {
                playerPositionMs += LATER_PLACE_MS - SAVED_PLACE_MS
                soundStops(Player.STATE_BUFFERING)
                soundReturns()
            }

            positions.row.isFinished shouldBe true
        }

    @Test
    fun `a pause and Play of a book marked finished is a new start`() =
        withRig {
            plays()
            positions.markFinished()

            isPlayWanted = false
            saysPlayIsNotWanted(local)
            soundStops(Player.STATE_READY)
            isPlayWanted = true
            soundReturns()

            positions.row.isFinished shouldBe false
        }

    @Test
    fun `Play from outside the app after a failure broke off the listen keeps a finished book finished`() =
        withRig {
            plays()
            positions.markFinished()
            val finished = positions.row

            // The app pauses the player that failed. The headset's Play then reaches the player and not the app.
            soundStops(Player.STATE_IDLE)
            isPlayWanted = false
            saysPlayIsNotWanted(local)
            brokenOffByFailure = BOOK
            isPlayWanted = true
            soundReturns()

            positions.row.isFinished shouldBe true
            positions.row.positionMs shouldBe finished.positionMs
        }

    @Test
    fun `Play from outside the app after a failure while paused is a new start`() =
        withRig {
            plays()
            positions.markFinished()

            isPlayWanted = false
            saysPlayIsNotWanted(local)
            soundStops(Player.STATE_IDLE)
            isPlayWanted = true
            soundReturns()

            positions.row.isFinished shouldBe false
        }

    @Test
    fun `a pause and Play while the book waits for audio is a new start`() =
        withRig {
            plays()
            positions.markFinished()

            soundStops(Player.STATE_BUFFERING)
            isPlayWanted = false
            saysPlayIsNotWanted(local)
            isPlayWanted = true
            soundReturns()

            positions.row.isFinished shouldBe false
        }

    @Test
    fun `a finished book the listener moves while it plays stays finished, though it too waits for audio`() =
        withRig {
            plays()
            positions.markFinished()

            seeksTo(LATER_PLACE_MS)

            positions.row.isFinished shouldBe true
            positions.row.positionMs shouldBe LATER_PLACE_MS
        }

    @Test
    fun `a finished book moved while it plays, then paused and played, is a new start`() =
        withRig {
            plays()
            positions.markFinished()
            seeksTo(LATER_PLACE_MS)

            pauses()
            isPlayWanted = true
            soundReturns()

            positions.row.isFinished shouldBe false
        }

    @Test
    fun `a book dragged into its end credits and back while it plays is never finished`() =
        withRig {
            plays()

            playerPositionMs = IN_END_CREDITS_MS
            soundStops(Player.STATE_BUFFERING)
            positions.row.isFinished shouldBe false
            positions.row.positionMs shouldBe IN_END_CREDITS_MS
            soundReturns()
            seeksTo(LATER_PLACE_MS)

            positions.row.isFinished shouldBe false
            positions.row.positionMs shouldBe LATER_PLACE_MS
        }

    @Test
    fun `a book paused in its end credits while it waits for audio is finished`() =
        withRig {
            plays()
            playerPositionMs = IN_END_CREDITS_MS
            soundStops(Player.STATE_BUFFERING)

            // Nothing sounds, so the player has only this to tell.
            isPlayWanted = false
            saysPlayIsNotWanted(local)

            positions.row.isFinished shouldBe true
        }

    @Test
    fun `a pause of the player that is not in use changes nothing`() =
        withRig {
            plays()
            playerPositionMs = IN_END_CREDITS_MS
            soundStops(Player.STATE_BUFFERING)

            saysPlayIsNotWanted(cast)

            positions.row.isFinished shouldBe false
        }

    @Test
    fun `a book marked finished stays finished when the app rewinds a little after a long wait`() =
        withRig {
            plays()
            positions.markFinished()
            soundStops(Player.STATE_BUFFERING)
            soundReturns()

            val _ = autoRewind.seekBack(5.seconds.inWholeMilliseconds)
            soundStops(Player.STATE_BUFFERING)
            soundReturns()

            playerPositionMs shouldBe SAVED_PLACE_MS - 5.seconds.inWholeMilliseconds
            positions.row.isFinished shouldBe true
        }

    @Test
    fun `a book marked finished stays finished when a stuck player is freed`() =
        withRig {
            plays()
            positions.markFinished()
            soundStops(Player.STATE_IDLE)

            recoversFromStuck() shouldBe true
            seeks shouldBe 1
            soundReturns()

            positions.row.isFinished shouldBe true
        }

    @Test
    fun `a book played again from its end is a new start`() =
        withRig {
            plays()
            positions.markFinished()

            soundStops(Player.STATE_ENDED)
            soundReturns()

            positions.row.isFinished shouldBe false
        }

    @Test
    fun `a finished book dragged to its very end, then played again, is a new start`() =
        withRig {
            plays()
            positions.markFinished()

            playerPositionMs = IN_END_CREDITS_MS
            soundStops(Player.STATE_BUFFERING)
            reachesTheEnd()
            playerPositionMs = SAVED_PLACE_MS
            soundReturns()

            positions.row.isFinished shouldBe false
        }

    @Test
    fun `an end told far from the end of the book ends the listen without finishing it`() =
        withRig {
            plays()
            soundStops(Player.STATE_BUFFERING)

            reachesTheEnd()

            progressTracker.isListeningTo(BOOK) shouldBe false
            positions.row.isFinished shouldBe false
        }

    @Test
    fun `a book that plays to its end on a cast device is finished`() =
        withRig {
            castsTo()
            plays(cast)
            playerPositionMs = IN_END_CREDITS_MS

            // A receiver that is done tells of no end: it goes idle, and still seems to want to play.
            soundStops(Player.STATE_IDLE, cast)

            positions.row.isFinished shouldBe true
        }

    @Test
    fun `a book another app talks over rests where it was, so that its place never outranks another device`() =
        withRig {
            plays()

            // Media3 still means to play while another app has the sound: the player is ready and silent.
            soundStops(Player.STATE_READY)

            progressTracker.isListeningTo(BOOK) shouldBe false
        }

    @Test
    fun `a failure while a book waits inside its end credits finishes nothing once it recovers`() =
        withRig {
            plays()
            playerPositionMs = IN_END_CREDITS_MS
            soundStops(Player.STATE_BUFFERING)

            recoversFromStuck() shouldBe true
            soundReturns()
            seeksTo(LATER_PLACE_MS)

            positions.row.isFinished shouldBe false
            positions.row.positionMs shouldBe LATER_PLACE_MS
        }

    @Test
    fun `a pause before the receiver answers keeps the place the book was cast from`() =
        withRig {
            plays()
            playerPositionMs = LATER_PLACE_MS
            soundStops(Player.STATE_BUFFERING)
            castsTo()

            // The cast player stands at 0 until its receiver tells where it is.
            playerPositionMs = 0L
            saysPlayIsNotWanted(cast)

            positions.row.positionMs shouldBe LATER_PLACE_MS
        }

    @Test
    fun `a book closed while it waits for audio leaves nothing for the next start to save`() =
        withRig {
            plays()
            soundStops(Player.STATE_BUFFERING)
            progressTracker.onPlaybackPaused(BOOK, playerPositionMs, speed = 1f, durationMs = DURATION_MS)
            val closed = positions.row

            // Loaded again, and paused before it sounds.
            playerPositionMs = LATER_PLACE_MS
            saysPlayIsNotWanted(local)

            positions.row shouldBe closed
        }

    @Test
    fun `a book another app silences while it waits for audio rests there`() =
        withRig {
            plays()
            soundStops(Player.STATE_BUFFERING)

            local.onPlaybackSuppressionReasonChanged(
                Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS,
            )

            progressTracker.isListeningTo(BOOK) shouldBe false
        }

    @Test
    fun `a stream that breaks in the last second of a part rests the player and the kept place where the part ends`() =
        withRig {
            val lastPart = part(startMs = LATER_PLACE_MS, endMs = DURATION_MS).copy(bookId = BOOK)
            playingPart = lastPart
            plays()
            playerPositionMs = DURATION_MS - 500

            streamBreaks()

            isPlayWanted shouldBe false
            playerPositionMs shouldBe lastPart.stopMs
            shownPositionMs shouldBe lastPart.stopMs
            // The end of the last part is kept as its beginning, where Play finds it.
            positions.row.positionMs shouldBe LATER_PLACE_MS
            positions.row.readingOrderEntryId shouldBe lastPart.entryId.value
        }

    @Test
    fun `a teardown of a book that is loaded but never played claims nothing`() =
        withRig {
            knownBook.value = BOOK
            playerPositionMs = LATER_PLACE_MS

            bookkeeper.saveCurrentPositionBlocking()

            positions.row.positionMs shouldBe SAVED_PLACE_MS
            positions.row.lastPlayedAtMs shouldBe LAST_PLAYED
        }
}

private const val LAST_PLAYED = 1_000L
private const val NOW = 2_000L

private fun withRig(
    isFinished: Boolean = false,
    block: suspend BookkeeperRig.() -> Unit,
) = runTest {
    val rig = BookkeeperRig(test = this, isFinished = isFinished)
    try {
        rig.block()
    } finally {
        rig.serviceScope.cancel()
    }
}

private fun twoFiles(firstMs: Long) =
    PlaybackTimeline.build(
        bookId = BOOK,
        files =
            [
                TimelineFileInput("af-1", "1.mp3", "mp3", firstMs, 1L, null, "https://s/1"),
                TimelineFileInput("af-2", "2.mp3", "mp3", DURATION_MS - firstMs, 1L, null, "https://s/2"),
            ],
    )

/** The bookkeeper as the service wires it, over a player and an active book the test moves. */
private class BookkeeperRig(
    val test: TestScope,
    isFinished: Boolean,
) {
    val serviceScope = CoroutineScope(StandardTestDispatcher(test.testScheduler))
    val knownBook = MutableStateFlow<BookId?>(null)
    var isPlayerPlaying = false
    var isPlayWanted = true
    private var playerState = Player.STATE_READY
    var playerPositionMs = SAVED_PLACE_MS

    /** How long the player finds the playing file to be. */
    var fileMs = DURATION_MS
    val timeline = MutableStateFlow<PlaybackTimeline?>(null)
    val positions = OneBookPositions(isFinished)

    /** The book whose listen a failure broke off, as the app's session tells it. */
    var brokenOffByFailure: BookId? = null

    /** The part of the book that plays, if only that does. */
    var playingPart: PlayingPart? = null

    /** How often the service stopped itself for want of use. */
    var idleStops = 0
        private set

    /** How often the end of a part was looked for. */
    var partEndChecks = 0
        private set

    /** How often the app itself moved the player. */
    var seeks = 0
        private set

    /** Where a paused player was said to have been moved to. */
    val movedAtRestTo = mutableListOf<Long>()

    /** Where the app was told the player is, when a part ended. */
    var shownPositionMs: Long? = null
        private set

    private val player =
        mock<ExoPlayer>(MockMode.autofill) {
            every { isPlaying } calls { isPlayerPlaying }
            every { playWhenReady } calls { isPlayWanted }
            every { playbackState } calls { playerState }
            every { currentPosition } calls { playerPositionMs }
            every { duration } calls { fileMs }
            every { playbackParameters } returns PlaybackParameters(1.0f)
            every { seekTo(any<Int>(), any<Long>()) } calls { seekedTo(it.arg(1)) }
            every { seekTo(any<Long>()) } calls { seekedTo(it.arg(0)) }
            every { pause() } calls { isPlayWanted = false }
        }

    val progressTracker =
        ProgressTracker(
            downloadRepository = mock(MockMode.autoUnit),
            positionRepository = positions,
            scope = CoroutineScope(Dispatchers.Unconfined),
            errorBus = ErrorBus(),
            nowMillis = { NOW },
            saveDispatcher = Dispatchers.Unconfined,
        )

    private val refusalTracker = PlaybackRefusalTracker()
    private val transport = ActiveTransport(refusalTracker)
    private val refusalNotifier = PlaybackRefusalNotifier(RuntimeEnvironment.getApplication())
    private val playbackManager =
        mock<PlaybackManager> {
            every { currentBookId } returns knownBook
            every { currentTimeline } returns timeline
        }

    val bookkeeper =
        PlaybackBookkeeper(
            host =
                object : PlaybackBookkeeperHost {
                    override fun activeTransportPlayer(): Player = player

                    override fun localPlayer(): ExoPlayer? = null

                    override fun playingPart(): PlayingPart? = playingPart

                    override fun checkPartEnd() {
                        partEndChecks++
                    }

                    override fun announceIdleRelease() = Unit

                    override fun stopService() {
                        idleStops++
                    }
                },
            serviceScope = serviceScope,
            transport = transport,
            gainProcessor = GainAudioProcessor(),
            playbackManager = playbackManager,
            playbackStateWriter = mock(MockMode.autoUnit),
            progressTracker = progressTracker,
            listeningSpans = NoListeningSpans,
            sleepTimerManager = SleepTimerManager(serviceScope),
            refusalNotifier = refusalNotifier,
            goesOnAfterFailure = { it == brokenOffByFailure },
        )

    private val partEnd =
        PartEnd(
            transport = RigTransport { playingPart },
            timeline = {
                PlaybackTimeline.build(
                    bookId = BOOK,
                    files = [TimelineFileInput("af-1", "1.mp3", "mp3", DURATION_MS, 1L, null, "https://s/1")],
                )
            },
            wakeAt = { _, _, _ -> {} },
            publish = { shownPositionMs = it },
            movedAtRest = { _, ms -> movedAtRestTo += ms },
        )

    private val errorHandler = PlaybackErrorHandler(progressTracker, tokenProvider = NoTokens)

    /** What the service listens to each player with. */
    val local: Player.Listener =
        LocalPlayerListener(
            localPlayer = { player },
            serviceScope = serviceScope,
            bookkeeper = bookkeeper,
            refusalTracker = refusalTracker,
            refusalNotifier = refusalNotifier,
            errorBus = ErrorBus(),
            errorHandler = errorHandler,
            progressTracker = progressTracker,
            playbackManager = playbackManager,
            endPart = { partEnd.end() },
            onSeek = { _, _ -> },
        )
    val cast: Player.Listener = CastPlaybackListener(bookkeeper, partEnd)

    /** What the hand-off to a cast device does with the listen. */
    fun castsTo() {
        bookkeeper.endWaitingListen()
        transport.handOff(TransportSource.CAST, endOutgoingListen = bookkeeper::endListen)
    }

    private fun seekedTo(positionMs: Long) {
        seeks++
        playerPositionMs = positionMs
    }

    /** The listener moves the playing book, which waits for audio there before it sounds again. */
    fun seeksTo(positionMs: Long) {
        playerPositionMs = positionMs
        soundStops(Player.STATE_BUFFERING)
        soundReturns()
    }

    /** The app moves the cast player, whatever that is doing. */
    fun jumpsOnCast(toMs: Long) {
        val from = positionInfo(playerPositionMs)
        playerPositionMs = toMs
        cast.onPositionDiscontinuity(from, positionInfo(toMs), Player.DISCONTINUITY_REASON_SEEK)
    }

    private fun positionInfo(ms: Long) = Player.PositionInfo(null, 0, null, null, 0, ms, ms, C.INDEX_UNSET, C.INDEX_UNSET)

    /** The listener pauses the playing book: the player tells of the pause before the stop it causes. */
    fun pauses() {
        isPlayWanted = false
        saysPlayIsNotWanted(local)
        soundStops(Player.STATE_READY)
    }

    fun saysPlayIsNotWanted(listener: Player.Listener) =
        listener.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)

    /** The player is at the end of what it has, silent already. */
    fun reachesTheEnd() {
        playerState = Player.STATE_ENDED
        local.onPlaybackStateChanged(Player.STATE_ENDED)
    }

    val autoRewind =
        AutoRewindSeeker(
            transport = RigTransport { null },
            timelineProvider = { null },
        )

    /** The rig's player as the service lends it to what moves it. */
    private inner class RigTransport(
        private val part: () -> PlayingPart?,
    ) : PlaybackTransport {
        override fun activeTransportPlayer(): Player = player

        override fun bookRelativePositionMs(): Long = playerPositionMs

        override fun playingPart(): PlayingPart? = part()

        override fun applyResumeSpeed(speed: Float) = Unit
    }

    /** The network goes: Media3 says what failed, and then that the sound has stopped. */
    fun streamBreaks() {
        local.onPlayerError(
            PlaybackException("network", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
        )
        soundStops(Player.STATE_IDLE)
        test.advanceTimeBy(1.milliseconds)
    }

    suspend fun recoversFromStuck(): Boolean =
        errorHandler.handle(
            error = PlaybackErrorHandler.ClassifiedError.Stuck("stuck"),
            player = player,
            currentBookId = BOOK,
            bookPositionMs = playerPositionMs,
            bookDurationMs = DURATION_MS,
            endPart = { null },
            onShowError = {},
        )

    fun plays(on: Player.Listener = local) {
        knownBook.value = BOOK
        soundReturns(on)
    }

    fun soundStops(
        state: Int,
        on: Player.Listener = local,
    ) {
        playerState = state
        isPlayerPlaying = false
        on.onIsPlayingChanged(false)
    }

    fun soundReturns(on: Player.Listener = local) {
        playerState = Player.STATE_READY
        isPlayerPlaying = true
        on.onIsPlayingChanged(true)
    }

    fun playsBeforeTheBookIsKnown() {
        isPlayerPlaying = true
        local.onIsPlayingChanged(true)
        knownBook.value = BOOK
    }
}

internal object NoTokens : AudioTokenRecovery {
    override fun currentToken(): String? = null

    override suspend fun refresh() = Unit
}

internal object NoListeningSpans : ListeningSpans {
    override suspend fun onPlay(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
    ) = Unit

    override suspend fun onPeriodicTick(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
    ) = Unit

    override suspend fun onPause(
        bookId: BookId,
        positionMs: Long,
    ) = Unit
}

/** The stored row of [bookId], last played at [LAST_PLAYED], moved by the same rules as the Room-backed repository. */
internal class OneBookPositions(
    isFinished: Boolean,
    bookId: BookId = BOOK,
) : PlaybackPositionRepository {
    var row =
        PlaybackPosition(
            bookId = bookId.value,
            positionMs = SAVED_PLACE_MS,
            playbackSpeed = 1.0f,
            hasCustomSpeed = false,
            volumeBoostDb = 0f,
            hasCustomBoost = false,
            measuredGainDb = null,
            updatedAtMs = LAST_PLAYED,
            syncedAtMs = null,
            lastPlayedAtMs = LAST_PLAYED,
            isFinished = isFinished,
        )
        private set

    fun markFinished() {
        row = row.copy(isFinished = true)
    }

    override suspend fun get(bookId: BookId): AppResult<PlaybackPosition?> = AppResult.Success(row)

    override suspend fun savePlaybackState(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> {
        row =
            when (update) {
                is PlaybackUpdate.PlaybackStarted -> {
                    row.copy(positionMs = update.positionMs)
                }

                is PlaybackUpdate.PeriodicUpdate -> {
                    row.copy(
                        positionMs = update.positionMs,
                        lastPlayedAtMs = NOW,
                        readingOrderEntryId = update.readingOrderEntryId,
                    )
                }

                is PlaybackUpdate.RestingPlace -> {
                    val isNewer = update.observedAt?.let { it > (row.lastPlayedAtMs ?: 0L) } == true
                    if (isNewer) row.copy(positionMs = update.positionMs, lastPlayedAtMs = update.observedAt) else row
                }

                is PlaybackUpdate.Restart -> {
                    row.copy(positionMs = update.positionMs, isFinished = false, lastPlayedAtMs = NOW)
                }

                is PlaybackUpdate.BookFinished -> {
                    row.copy(positionMs = update.finalPositionMs, isFinished = true, lastPlayedAtMs = NOW)
                }

                is PlaybackUpdate.Position,
                is PlaybackUpdate.Speed,
                is PlaybackUpdate.SpeedReset,
                is PlaybackUpdate.VolumeBoost,
                is PlaybackUpdate.BoostReset,
                is PlaybackUpdate.MeasuredGain,
                is PlaybackUpdate.PlaybackPaused,
                is PlaybackUpdate.MarkComplete,
                is PlaybackUpdate.FinishedByParts,
                PlaybackUpdate.DiscardProgress,
                is PlaybackUpdate.DismissFinishedCard,
                is PlaybackUpdate.SettlePartsQuestion,
                is PlaybackUpdate.PutBack,
                -> {
                    error("$update is not part of these tests")
                }
            }
        return AppResult.Success(Unit)
    }

    override fun observeAll(): Flow<Map<BookId, PlaybackPosition>> = TODO("not used")

    override fun observe(bookId: BookId): Flow<PlaybackPosition?> = TODO("not used")

    override suspend fun delete(bookId: BookId) = TODO("not used")

    override suspend fun markComplete(
        bookId: BookId,
        startedAt: Long?,
        finishedAt: Long?,
    ) = TODO("not used")

    override suspend fun discardProgress(bookId: BookId) = TODO("not used")

    override suspend fun restartBook(bookId: BookId) = TODO("not used")
}
