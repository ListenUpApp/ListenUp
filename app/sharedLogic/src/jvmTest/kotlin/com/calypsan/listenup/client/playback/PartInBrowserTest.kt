package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent

/** A browser's one audio element is emptied for each load, before the server is asked for the audio. */
@OptIn(ExperimentalCoroutinesApi::class)
class PartInBrowserTest :
    FunSpec({

        test("the last place of a story is kept as one in that story, when the next story of its book is picked") {
            browserSpec {
                hears(firstStory, to = 50 * MIN)
                heard(4_000)
                server.hold()
                session.session.partPlay.play(onRecord(lastStory))
                testScope.runCurrent()
                place(tales).positionMs shouldBe 50 * MIN + 4_000
                place(tales).readingOrderEntryId shouldBe firstStory.value

                server.release()
                testScope.runCurrent()
                soundsAs?.entryId shouldBe lastStory
                player.positionMs.value shouldBe STORY_ENDS
            }
        }

        test("the last place of a story is kept as one in that story, when its book is opened somewhere else") {
            browserSpec {
                hears(firstStory, to = 50 * MIN)
                heard(4_000)
                server.hold()
                session.session.playBook(tales, 90 * MIN)
                testScope.runCurrent()
                place(tales).positionMs shouldBe 50 * MIN + 4_000
                place(tales).readingOrderEntryId shouldBe firstStory.value

                server.release()
                testScope.runCurrent()
                soundsAs.shouldBeNull()
                player.positionMs.value shouldBe 90 * MIN
            }
        }

        test("the last place of the book itself is kept as the book's, when a story of it is picked") {
            browserSpec {
                playing(tales, 30 * MIN)
                heard(4_000)
                server.hold()
                session.session.partPlay.play(onRecord(lastStory))
                testScope.runCurrent()
                place(tales).positionMs shouldBe 30 * MIN + 4_000
                place(tales).readingOrderEntryId.shouldBeNull()
            }
        }

        test("emptying the audio element saves no place at the start of the book") {
            browserSpec {
                hears(firstStory, to = 50 * MIN)
                saves.clear()
                session.session.partPlay.play(onRecord(lastStory))
                testScope.runCurrent()
                saves.filterIsInstance<PlaybackUpdate.PeriodicUpdate>().filter { it.positionMs < STORY_STARTS } shouldBe []
                saves.filterIsInstance<PlaybackUpdate.PlaybackStarted>().map { it.positionMs } shouldBe [STORY_ENDS]
            }
        }

        test("Play once a story has ended starts it over") {
            browserSpec {
                hears(firstStory, to = 59 * MIN)
                heard(MIN)
                session.loaded.phase shouldBe PlayerPhase.Finished

                session.session.playPause()
                testScope.runCurrent()
                soundsAs?.entryId shouldBe firstStory
                player.positionMs.value shouldBe STORY_STARTS
                session.loaded.phase shouldBe PlayerPhase.Playing
            }
        }
    })

private fun browserSpec(block: suspend JumpRig.() -> Unit) =
    jumpSpec(inBrowser = true) {
        bothStories()
        block()
    }
