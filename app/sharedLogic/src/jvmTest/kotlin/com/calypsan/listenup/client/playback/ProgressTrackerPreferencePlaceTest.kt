package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private val BOOK = BookId("book-1")
private val OTHER_BOOK = BookId("book-2")
private const val PLAYER_AT = 5_000L

/** A preference change carries the player's place only while the listener is listening to that book. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProgressTrackerPreferencePlaceTest :
    FunSpec({
        test("while the book plays, every preference carries the player's place") {
            runTest {
                changesAfter { start(BOOK) } shouldContainExactly changesAt(PLAYER_AT)
            }
        }

        test("while the book is paused, no preference carries a place") {
            runTest {
                changesAfter {
                    start(BOOK)
                    onPlaybackPaused(BOOK, positionMs = PLAYER_AT, speed = 1.0f, durationMs = 0L)
                } shouldContainExactly changesAt(null)
            }
        }

        test("before the book has played, and while another one plays, no preference carries a place") {
            runTest {
                changesAfter { } shouldContainExactly changesAt(null)
                changesAfter { start(OTHER_BOOK) } shouldContainExactly changesAt(null)
            }
        }
    })

private fun ProgressTracker.start(bookId: BookId) = onPlaybackStarted(bookId, positionMs = 0L, speed = 1.0f, durationMs = 0L)

/** The five preference updates as they are saved with the player's place at [positionMs]. */
private fun changesAt(positionMs: Long?): List<PlaybackUpdate> =
    [
        PlaybackUpdate.Speed(positionMs = positionMs, speed = 1.5f, custom = true),
        PlaybackUpdate.SpeedReset(positionMs = positionMs, defaultSpeed = 1.25f),
        PlaybackUpdate.VolumeBoost(boostDb = 6f, custom = true, positionMs = positionMs),
        PlaybackUpdate.BoostReset(defaultBoostDb = 3f, positionMs = positionMs),
        PlaybackUpdate.MeasuredGain(gainDb = -2.5f, positionMs = positionMs),
    ]

/** What the tracker saves when all five preferences change, once [prepare] has put it in the state under test. */
private fun TestScope.changesAfter(prepare: ProgressTracker.() -> Unit): List<PlaybackUpdate> {
    val positions = RecordingPositions()
    val tracker = buildProgressTracker(scope = this, positionRepository = positions)
    tracker.prepare()
    advanceUntilIdle()
    positions.saved.clear()

    tracker.onSpeedChanged(BOOK, PLAYER_AT, newSpeed = 1.5f)
    tracker.onSpeedReset(BOOK, PLAYER_AT, defaultSpeed = 1.25f)
    tracker.onVolumeBoostChanged(BOOK, PLAYER_AT, newBoostDb = 6f)
    tracker.onBoostReset(BOOK, PLAYER_AT, defaultBoostDb = 3f)
    tracker.onMeasuredGain(BOOK, PLAYER_AT, gainDb = -2.5f)
    advanceUntilIdle()
    return positions.saved.toList()
}

private class RecordingPositions(
    private val delegate: FakePlaybackPositionRepository = FakePlaybackPositionRepository(),
) : PlaybackPositionRepository by delegate {
    val saved = mutableListOf<PlaybackUpdate>()

    override suspend fun savePlaybackState(
        bookId: BookId,
        update: PlaybackUpdate,
    ) = delegate.savePlaybackState(bookId, update).also { saved += update }
}
