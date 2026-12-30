package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.client.playback.NEWEST
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.client.data.repository.ListeningHistoryRepositoryImpl
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.playback.JumpRig
import com.calypsan.listenup.client.playback.MIN
import com.calypsan.listenup.client.playback.STORY_ENDS
import com.calypsan.listenup.client.playback.STORY_STARTS
import com.calypsan.listenup.client.playback.firstStory
import com.calypsan.listenup.client.playback.hears
import com.calypsan.listenup.client.playback.lastStory
import com.calypsan.listenup.client.playback.partSpec
import com.calypsan.listenup.client.playback.realPartsOnRecord
import com.calypsan.listenup.client.playback.tales
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone

/** Starting a part of a book from a screen that names one. */
@OptIn(ExperimentalCoroutinesApi::class)
class PartStarterViewModelTest :
    FunSpec({
        test("a part starts at its beginning, inside the tap, and tells the place it left") {
            starterSpec { starter ->
                playing(tales, 90 * MIN)
                testScope.runCurrent()

                starter.events.test {
                    starter.play(firstStory.value, askFirst = false)
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                    testScope.runCurrent()
                    val started = awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                    started.name shouldBe "The Snow Queen"
                    started.left.shouldNotBeNull().bookMs shouldBe 90 * MIN
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                    player.positionMs.value shouldBe STORY_STARTS

                    started.undo.undo()
                    testScope.runCurrent()
                    player.positionMs.value shouldBe 90 * MIN
                    tracker.parts.of(tales).shouldBeNull()
                }
            }
        }

        test("a second tap on the part keeps the way back of the first") {
            starterSpec { starter ->
                playing(tales, 90 * MIN)
                testScope.runCurrent()

                starter.events.test {
                    starter.play(firstStory.value, askFirst = false)
                    starter.play(firstStory.value, askFirst = false)
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                    val second = awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                    second.left.shouldNotBeNull().bookMs shouldBe 90 * MIN

                    second.undo.undo()
                    testScope.runCurrent()
                    player.positionMs.value shouldBe 90 * MIN
                    tracker.parts.of(tales).shouldBeNull()
                }
            }
        }

        test("so does one on a paused part that another device had overtaken") {
            starterSpec { starter ->
                hears(firstStory, to = 30 * MIN)
                pause()
                savePlace(tales, 90 * MIN, lastPlayedAt = NEWEST)
                idle(NEWEST)
                testScope.runCurrent()

                starter.events.test {
                    starter.play(firstStory.value, askFirst = false)
                    starter.play(firstStory.value, askFirst = false)
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                    val second = awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                    second.left.shouldNotBeNull().bookMs shouldBe 90 * MIN
                }
            }
        }

        test("asked first, it moves nothing while a place would be lost") {
            starterSpec { starter ->
                savePlace(tales, 90 * MIN)

                starter.events.test {
                    starter.play(firstStory.value, askFirst = true)
                    testScope.runCurrent()
                    val asked = awaitItem().shouldBeInstanceOf<PartStarterEvent.WouldLosePlace>()
                    asked.entryId shouldBe firstStory.value
                    asked.lost.bookMs shouldBe 90 * MIN
                    tracker.parts.of(tales).shouldBeNull()

                    starter.play(asked.entryId, askFirst = false)
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                }
            }
        }

        test("a part left halfway goes on there, which loses no place") {
            starterSpec { starter ->
                hears(firstStory, to = 30 * MIN)
                pause()

                starter.events.test {
                    starter.play(firstStory.value, askFirst = true)
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>().left.shouldBeNull()
                    player.positionMs.value shouldBe 30 * MIN
                }
            }
        }

        test("a paused part tells of the place another device got to in the book since, which playing it overwrites") {
            starterSpec { starter ->
                hears(firstStory, to = 30 * MIN)
                pause()
                savePlace(tales, 90 * MIN, lastPlayedAt = NEWEST)
                // That was before now, so what the listener picks here stands.
                idle(NEWEST)
                testScope.runCurrent()

                starter.events.test {
                    starter.play(firstStory.value, askFirst = false)
                    testScope.runCurrent()
                    val started = awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                    started.left.shouldNotBeNull().bookMs shouldBe 90 * MIN
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                }
            }
        }

        test("a place another device got to in the same part is no place lost") {
            starterSpec { starter ->
                hears(firstStory, to = 30 * MIN)
                pause()
                savePlace(tales, 40 * MIN, lastPlayedAt = NEWEST, entryId = firstStory)
                testScope.runCurrent()

                starter.events.test {
                    starter.play(firstStory.value, askFirst = false)
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>().left.shouldBeNull()
                    player.positionMs.value shouldBe 40 * MIN
                }
            }
        }

        test("the part that plays never asks, however long ago its place was saved") {
            starterSpec(serviceSaves = true) { starter ->
                startService()
                hears(firstStory, to = 30 * MIN)
                pause()
                session.session.playPause()
                testScope.runCurrent()
                player.advancePosition(30 * MIN + 20_000L)
                testScope.runCurrent()
                place(tales).positionMs shouldBe 30 * MIN

                starter.events.test {
                    starter.play(firstStory.value, askFirst = true)
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>().left.shouldBeNull()
                    player.positionMs.value shouldBe 30 * MIN + 20_000L
                }
            }
        }

        test("Start over begins at the part's first chapter, and Undo goes back to where it was left") {
            starterSpec { starter ->
                hears(firstStory, to = 30 * MIN)
                pause()

                starter.events.test {
                    starter.startOver(firstStory.value)
                    testScope.runCurrent()
                    val started = awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>()
                    started.left.shouldNotBeNull().bookMs shouldBe 30 * MIN
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                    player.positionMs.value shouldBe STORY_STARTS

                    started.undo.undo()
                    testScope.runCurrent()
                    player.positionMs.value shouldBe 30 * MIN
                    tracker.parts.of(tales)?.entryId shouldBe firstStory
                }
            }
        }

        test("a book never started has no place to lose") {
            starterSpec { starter ->
                starter.events.test {
                    starter.play(lastStory.value, askFirst = true)
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PartStarterEvent.Started>().left.shouldBeNull()
                    player.positionMs.value shouldBe STORY_ENDS
                }
            }
        }

        test("a part that is in no order any more, or out of reach, starts nothing and says so") {
            starterSpec { starter ->
                errorBus.errors.test {
                    starter.play("gone", askFirst = false)
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                    starter.startOver("gone")
                    testScope.runCurrent()
                    awaitItem().shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                }
                player.calls.shouldBeEmpty()
            }
        }
    })

@OptIn(ExperimentalCoroutinesApi::class)
private fun starterSpec(
    serviceSaves: Boolean = false,
    block: suspend JumpRig.(PartStarterViewModel) -> Unit,
) = partSpec(serviceSaves = serviceSaves) {
    Dispatchers.setMain(StandardTestDispatcher(testScope.testScheduler))
    val starter =
        PartStarterViewModel(
            partsOnRecord = realPartsOnRecord(db),
            placeJump = jump,
            history =
                ListeningHistoryRepositoryImpl(
                    dao = db.listeningHistoryDao(),
                    chapterDao = db.chapterDao(),
                    authSession = FakeAuthSession(userId = "u1"),
                    imageStorage = mock<ImageStorage> { every { getCoverPath(any()) } returns "/covers/b.jpg" },
                    deviceInfo = { DeviceInfo(deviceName = "Test phone") },
                    statsZone = flowOf { TimeZone.UTC },
                ),
            errorBus = errorBus,
        )
    try {
        testScope.runCurrent()
        block(starter)
    } finally {
        starter.viewModelScope.coroutineContext.job
            .cancelAndJoin()
        Dispatchers.resetMain()
    }
}
