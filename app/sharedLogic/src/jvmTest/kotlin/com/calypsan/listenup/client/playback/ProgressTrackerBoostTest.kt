package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private val BOOK_ID = BookId("book-1")

/**
 * Boost-domain analogues of [PlaybackManagerSpeedTest]'s speed-path pins, exercised
 * directly against [ProgressTracker] (no [PlaybackManager] in this chain). Each handler
 * is a bare launch+save+fold — unlike [ProgressTracker.onSpeedChanged] /
 * [ProgressTracker.onSpeedReset], boost fields do not live in [SessionState], so there
 * is no session-state bookkeeping to pin here. Each carries the player's place because
 * the book is playing; [ProgressTrackerPreferencePlaceTest] pins what happens when it is not.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProgressTrackerBoostTest :
    FunSpec({
        test("onVolumeBoostChanged saves PlaybackUpdate.VolumeBoost") {
            runTest {
                val positionRepository = defaultPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positionRepository)

                tracker.onPlaybackStarted(BOOK_ID, positionMs = 1_000L, speed = 1.0f, durationMs = 0L)
                tracker.onVolumeBoostChanged(BOOK_ID, positionMs = 5_000L, newBoostDb = 6f)
                advanceUntilIdle()

                verifySuspend(VerifyMode.exactly(1)) {
                    positionRepository.savePlaybackState(
                        any(),
                        matches<PlaybackUpdate>({ "VolumeBoost(boostDb=6.0, custom=true, positionMs=5000)" }) { update ->
                            update is PlaybackUpdate.VolumeBoost &&
                                update.boostDb == 6f &&
                                update.custom &&
                                update.positionMs == 5_000L
                        },
                    )
                }
            }
        }

        test("onBoostReset saves PlaybackUpdate.BoostReset") {
            runTest {
                val positionRepository = defaultPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positionRepository)

                tracker.onPlaybackStarted(BOOK_ID, positionMs = 1_000L, speed = 1.0f, durationMs = 0L)
                tracker.onBoostReset(BOOK_ID, positionMs = 7_000L, defaultBoostDb = 3f)
                advanceUntilIdle()

                verifySuspend(VerifyMode.exactly(1)) {
                    positionRepository.savePlaybackState(
                        any(),
                        matches<PlaybackUpdate>({ "BoostReset(defaultBoostDb=3.0, positionMs=7000)" }) { update ->
                            update is PlaybackUpdate.BoostReset &&
                                update.defaultBoostDb == 3f &&
                                update.positionMs == 7_000L
                        },
                    )
                }
            }
        }

        test("onMeasuredGain saves PlaybackUpdate.MeasuredGain") {
            runTest {
                val positionRepository = defaultPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positionRepository)

                tracker.onPlaybackStarted(BOOK_ID, positionMs = 1_000L, speed = 1.0f, durationMs = 0L)
                tracker.onMeasuredGain(BOOK_ID, positionMs = 9_000L, gainDb = -2.5f)
                advanceUntilIdle()

                verifySuspend(VerifyMode.exactly(1)) {
                    positionRepository.savePlaybackState(
                        any(),
                        matches<PlaybackUpdate>({ "MeasuredGain(gainDb=-2.5, positionMs=9000)" }) { update ->
                            update is PlaybackUpdate.MeasuredGain &&
                                update.gainDb == -2.5f &&
                                update.positionMs == 9_000L
                        },
                    )
                }
            }
        }

        // C-C06: onBookFinished previously called markComplete (which never writes positionMs) —
        // it must route through savePlaybackState(BookFinished) so the true final position lands.
        test("onBookFinished saves PlaybackUpdate.BookFinished") {
            runTest {
                val positionRepository = defaultPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positionRepository)

                tracker.onBookFinished(BOOK_ID, positionMs = 123_000L, durationMs = 123_000L)
                advanceUntilIdle()

                verifySuspend(VerifyMode.exactly(1)) {
                    positionRepository.savePlaybackState(
                        any(),
                        matches<PlaybackUpdate>({ "BookFinished(finalPositionMs=123000)" }) {
                            it is PlaybackUpdate.BookFinished && it.finalPositionMs == 123_000L
                        },
                    )
                }
            }
        }
    })
