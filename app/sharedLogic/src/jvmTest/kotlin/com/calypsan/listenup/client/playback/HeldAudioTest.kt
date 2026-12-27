package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.test.fake.FakePlayer
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

private const val IN_CREDITS = TALES_MS - 20_000

/**
 * The listener picks something else, and it doesn't reach the player. What the player holds is still what it was given,
 * so a headset plays that on, and the app follows.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HeldAudioTest :
    FunSpec({
        [false, true].forEach { isCalledOff ->
            context(if (isCalledOff) "after a load that was called off," else "after a load that failed,") {
                test("a last part that had ended starts over, and its end finishes nothing") {
                    heldSpec {
                        hears(lastStory, to = IN_CREDITS)
                        heard(20_000)
                        loadEndsEarly(isCalledOff) { session.session.playBook(tales, null) }

                        headsetPlays()
                        player.positionMs.value shouldBe STORY_ENDS
                        heard(TALES_MS - STORY_ENDS)
                        place(tales).isFinished shouldBe false
                        manager.playing.value shouldBe false
                    }
                }

                test("a part goes on to its own end, though the book was picked") {
                    heldSpec {
                        hears(firstStory, to = 50 * MIN)
                        pause()
                        loadEndsEarly(isCalledOff) { session.session.playBook(tales, 0L) }

                        headsetPlays()
                        session.session.playingPart.value
                            ?.entryId shouldBe firstStory
                        heard(20 * MIN)
                        player.positionMs.value shouldBe STORY_ENDS - 1
                        place(tales).readingOrderEntryId shouldBe firstStory.value
                        session.loaded.phase shouldBe PlayerPhase.Finished
                    }
                }

                test("the app goes on with the part a headset plays, not with the one that was picked") {
                    heldSpec {
                        hears(firstStory, to = 50 * MIN)
                        pause()
                        loadEndsEarly(isCalledOff) { session.session.partPlay.play(onRecord(lastStory)) }

                        headsetPlays()
                        session.session.playingPart.value
                            ?.entryId shouldBe firstStory
                        session.loaded.phase shouldBe PlayerPhase.Playing
                        headsetPauses()
                        val calls = player.calls.size
                        session.session.playPause()
                        testScope.runCurrent()
                        player.calls.drop(calls) shouldBe [FakePlayer.Call.Play]
                    }
                }

                test("a part of a finished book leaves it finished") {
                    heldSpec {
                        finishTales()
                        hears(firstStory, to = 50 * MIN)
                        pause()
                        loadEndsEarly(isCalledOff) { session.session.playBook(tales, null) }

                        headsetPlays()
                        heard(5 * MIN)
                        headsetPauses()
                        place(tales).isFinished shouldBe true
                        place(tales).positionMs shouldBe 55 * MIN
                    }
                }

                test("the listener hears once that the load failed, and only if it did") {
                    heldSpec {
                        val errors = errorsShown()
                        hears(firstStory, to = 50 * MIN)
                        pause()
                        loadEndsEarly(isCalledOff) { session.session.playBook(tales, 0L) }
                        errors.shouldBeEmpty()

                        headsetPlays()
                        errors.map { it::class } shouldBe if (isCalledOff) [] else [PlaybackError.ConnectionLost::class]
                        headsetPauses()
                        headsetPlays()
                        errors.size shouldBe if (isCalledOff) 0 else 1
                    }
                }

                test("a part of the book goes on, though the book was picked from its start") {
                    heldSpec {
                        hears(lastStory, to = 80 * MIN)
                        pause()
                        loadEndsEarly(isCalledOff) { session.session.playBook(tales, 0L) }

                        headsetPlays()
                        heard(10 * MIN)
                        headsetPauses()
                        place(tales).positionMs shouldBe 90 * MIN
                        place(tales).readingOrderEntryId shouldBe lastStory.value
                    }
                }
            }
        }

        test("a part paused in the credits outlives two loads of the book called off at the player") {
            heldSpec {
                hears(lastStory, to = IN_CREDITS)
                pause()
                repeat(2) { round ->
                    playerIsReached = CompletableDeferred()
                    if (round == 0) session.session.playBook(tales, null) else session.session.playPause()
                    testScope.runCurrent()
                    session.session.pause()
                    testScope.runCurrent()
                    playerIsReached = null
                }

                headsetPlays()
                player.emitState(PlaybackState.Ended)
                testScope.runCurrent()
                place(tales).isFinished shouldBe false
            }
        }

        test("a part that a headset plays while the book is on its way ends as the part") {
            heldSpec {
                hears(lastStory, to = IN_CREDITS)
                pause()
                playerIsReached = CompletableDeferred()
                session.session.playBook(tales, null)
                testScope.runCurrent()

                headsetPlays()
                session.session.pause()
                testScope.runCurrent()
                player.emitState(PlaybackState.Ended)
                testScope.runCurrent()
                place(tales).isFinished shouldBe false
            }
        }

        test("a part that sounds while the queue of another is on its way is shown until that lands") {
            heldSpec {
                hears(firstStory, to = 50 * MIN)
                pause()
                isQueueLate = true
                session.session.partPlay.play(onRecord(lastStory))
                testScope.runCurrent()

                headsetPlays()
                session.session.playingPart.value
                    ?.entryId shouldBe firstStory
                heard(5 * MIN)

                queueLands()
                soundsAs?.entryId shouldBe lastStory
                session.session.playingPart.value
                    ?.entryId shouldBe lastStory
                player.positionMs.value shouldBe STORY_ENDS
                place(tales).readingOrderEntryId shouldBe lastStory.value
            }
        }

        test("moves the listener made for the book that failed to load don't move the end of the part") {
            heldSpec {
                finishTales()
                hears(lastStory, to = IN_CREDITS)
                pause()
                loadEndsEarly(isCalledOff = false) { session.session.playBook(tales, null) }
                session.session.seekTo(10 * MIN)
                testScope.runCurrent()

                headsetPlays()
                player.emitState(PlaybackState.Ended)
                testScope.runCurrent()
                place(tales).isFinished shouldBe true
                session.session.playingPart.value
                    ?.entryId shouldBe lastStory
            }
        }

        test("the listener hears once that the player couldn't be reached, when a headset plays what it has") {
            heldSpec {
                val errors = errorsShown()
                hears(firstStory, to = 50 * MIN)
                pause()
                isPlayerOutOfReach = true
                session.session.playBook(tales, 0L)
                testScope.runCurrent()
                session.loaded.phase.shouldBeInstanceOf<PlayerPhase.Failed>()
                errors.shouldBeEmpty()

                headsetPlays()
                session.loaded.phase shouldBe PlayerPhase.Playing
                session.session.playingPart.value
                    ?.entryId shouldBe firstStory
                errors.map { it::class } shouldBe [PlaybackError.CouldNotStart::class]
                headsetPauses()
                headsetPlays()
                errors.size shouldBe 1
            }
        }

        test("a listener who dismissed that the player couldn't be reached doesn't hear it again from a headset's Play") {
            heldSpec {
                val errors = errorsShown()
                hears(firstStory, to = 50 * MIN)
                pause()
                isPlayerOutOfReach = true
                session.session.playBook(tales, 0L)
                testScope.runCurrent()
                session.session.dismissError()
                testScope.runCurrent()

                headsetPlays()
                session.session.playingPart.value
                    ?.entryId shouldBe firstStory
                errors.shouldBeEmpty()
            }
        }

        [false, true].forEach { isDismissed ->
            test("a start that never settled is told of ${if (isDismissed) "no more once dismissed" else "once"}") {
                heldSpec {
                    val errors = errorsShown()
                    hears(firstStory, to = 50 * MIN)
                    pause()
                    // The player never takes the queue, and never says so.
                    isQueueLate = true
                    session.session.playBook(tales, 0L)
                    testScope.runCurrent()
                    manager.setPlaybackState(PlaybackState.Buffering)
                    testScope.advanceTimeBy(2 * MIN)
                    testScope.runCurrent()
                    session.loaded.phase.shouldBeInstanceOf<PlayerPhase.Failed>()
                    if (isDismissed) session.session.dismissError()
                    testScope.runCurrent()
                    errors.shouldBeEmpty()

                    headsetPlays()
                    session.session.playingPart.value
                        ?.entryId shouldBe firstStory
                    errors.map { it::class } shouldBe
                        if (isDismissed) [] else [PlaybackError.CouldNotStart::class]
                    headsetPauses()
                    headsetPlays()
                    errors.size shouldBe if (isDismissed) 0 else 1
                }
            }
        }

        context("a car that picks the book") {
            test("partway through a story goes on with that story") {
                heldSpec {
                    hears(lastStory, to = 80 * MIN)
                    pause()
                    carPicks(tales)
                    soundsAs?.entryId shouldBe lastStory
                    player.positionMs.value shouldBe 80 * MIN
                }
            }

            [firstStory to STORY_STARTS, lastStory to STORY_ENDS].forEach { [story, startMs] ->
                test("once its ${story.value} story has ended starts that story over") {
                    heldSpec {
                        val endMs = onRecord(story).endMs
                        hears(story, to = endMs - MIN)
                        heard(MIN)
                        session.loaded.phase shouldBe PlayerPhase.Finished

                        carPicks(tales)
                        soundsAs?.entryId shouldBe story
                        player.positionMs.value shouldBe startMs
                        session.loaded.phase shouldBe PlayerPhase.Playing
                        place(tales).isFinished shouldBe false
                    }
                }
            }
        }

        test("a chapter outside a part that has ended starts there") {
            heldSpec {
                chaptersOfTales()
                hears(firstStory, to = 59 * MIN)
                heard(MIN)
                session.loaded.phase shouldBe PlayerPhase.Finished

                session.session.seekToChapter(2)
                testScope.runCurrent()
                player.positionMs.value shouldBe STORY_ENDS
                session.loaded.phase shouldBe PlayerPhase.Playing
            }
        }

        context("a chapter outside a paused part of a finished book") {
            test("starts to play, as a new listen") {
                heldSpec {
                    chaptersOfTales()
                    finishTales()
                    hears(firstStory, to = 50 * MIN)
                    pause()

                    session.session.seekToChapter(2)
                    testScope.runCurrent()
                    session.loaded.phase shouldBe PlayerPhase.Playing
                    player.positionMs.value shouldBe STORY_ENDS
                    session.session.playingPart.value
                        .shouldBeNull()
                    place(tales).isFinished shouldBe false
                }
            }

            [false, true].forEach { isCalledOff ->
                test("is where it starts once its load ${if (isCalledOff) "was called off" else "failed"}") {
                    heldSpec {
                        chaptersOfTales()
                        finishTales()
                        hears(firstStory, to = 50 * MIN)
                        pause()
                        loadEndsEarly(isCalledOff) { session.session.seekToChapter(2) }

                        session.session.playPause()
                        testScope.runCurrent()
                        player.positionMs.value shouldBe STORY_ENDS
                    }
                }
            }
        }

        test("a failure stopped the part, and a chapter outside it is where Retry starts the book") {
            heldSpec {
                chaptersOfTales()
                hears(firstStory, to = 50 * MIN)
                player.emitState(PlaybackState.Error(PlaybackError.ConnectionLost()))
                testScope.testScheduler.advanceTimeBy(2 * MIN)
                testScope.runCurrent()
                session.loaded.phase.shouldBeInstanceOf<PlayerPhase.Failed>()

                session.session.seekToChapter(2)
                testScope.runCurrent()
                soundsAs?.entryId shouldBe firstStory
                session.session.retry()
                testScope.runCurrent()
                player.positionMs.value shouldBe STORY_ENDS
                soundsAs.shouldBeNull()
            }
        }
    })

private fun JumpRig.errorsShown(): List<AppError> =
    mutableListOf<AppError>().also { shown ->
        val _ = session.scope.launch { errorBus.errors.collect { shown += it } }
        testScope.runCurrent()
    }

/** [partSpec] on Android, where a headset reaches the player without the app. */
private fun heldSpec(block: suspend JumpRig.() -> Unit) =
    partSpec(serviceSaves = true) {
        startService()
        block()
    }
