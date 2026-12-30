package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent

/**
 * What a book is called outside the app's own screens is what Play then plays, through the real player over a real Room
 * table. Every case names the book first and presses Play after.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WhatPlaysTest :
    FunSpec({
        context("a story another device played last is what is named, and what Play plays,") {
            test("with the book itself paused here") {
                partSpec {
                    playing(tales, 10 * MIN)
                    pause()
                    playedElsewhere(lastStory)
                    isCalledAndPlays("The Little Match Girl", lastStory)
                    player.positionMs.value shouldBe 90 * MIN
                }
            }

            test("with the book itself restored and not opened yet") {
                partSpec {
                    savePlace(tales, 10 * MIN)
                    session.loadedBooks.setLoaded(tales)
                    testScope.runCurrent()
                    playedElsewhere(lastStory)
                    isCalledAndPlays("The Little Match Girl", lastStory)
                }
            }

            test("with another story of it paused here") {
                partSpec {
                    hears(firstStory, to = 10 * MIN)
                    pause()
                    playedElsewhere(lastStory)
                    isCalledAndPlays("The Little Match Girl", lastStory)
                }
            }

            test("with another story of it at its end here") {
                partSpec {
                    hears(firstStory, to = STORY_ENDS)
                    playedElsewhere(lastStory)
                    isCalledAndPlays("The Little Match Girl", lastStory)
                }
            }
        }

        test("the book itself, played elsewhere since, is named and plays instead of the story paused here") {
            partSpec {
                hears(firstStory, to = 10 * MIN)
                pause()
                playedElsewhere(entryId = null)
                isCalledAndPlays("The Great Gatsby", null)
            }
        }

        test("a story paused here goes on, by its name") {
            partSpec {
                hears(firstStory, to = 10 * MIN)
                pause()
                isCalledAndPlays("The Snow Queen", firstStory)
                player.positionMs.value shouldBe 10 * MIN
            }
        }

        test("a story that was given another name goes by that, without being loaded again") {
            partSpec {
                hears(firstStory, to = 10 * MIN)
                story(firstStory, startMs = STORY_STARTS, endMs = STORY_ENDS, name = "Kay and Gerda")
                testScope.runCurrent()
                session.playedName.of(tales) shouldBe "Kay and Gerda"
            }
        }

        [true, false].forEach { isService ->
            test("a book marked as finished with a story paused midway starts over as the book, service: $isService") {
                partSpec(serviceSaves = isService) {
                    if (isService) startService()
                    hears(firstStory, to = 10 * MIN)
                    pause()
                    positions.markComplete(tales)
                    testScope.runCurrent()
                    isCalledAndPlays("The Great Gatsby", null)
                    player.positionMs.value shouldBe 0L
                }
            }
        }
    })

private suspend fun JumpRig.playedElsewhere(entryId: ReadingOrderEntryId?) {
    savePlace(tales, 90 * MIN, entryId = entryId, lastPlayedAt = NEWEST)
    testScope.runCurrent()
}

private suspend fun JumpRig.isCalledAndPlays(
    name: String,
    entryId: ReadingOrderEntryId?,
) {
    session.playedName.of(tales) shouldBe name
    (
        session.whatPlays
            .observe(tales)
            .first()
            .part
            ?.name ?: "The Great Gatsby"
    ) shouldBe name
    session.session.playBookFor(CallerStart(tales))
    testScope.runCurrent()
    session.loaded.phase shouldBe PlayerPhase.Playing
    val held = tracker.parts.heldAs(tales)?.entryId
    if (entryId == null) held.shouldBeNull() else held shouldBe entryId
}
