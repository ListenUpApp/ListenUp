package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent

/** The way back after a long skip, while a part of a book plays: it leads into that part, and nowhere else. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaceLeftInPartTest :
    FunSpec({
        test("a long skip inside the part offers the way back, also from its end") {
            partSpec {
                skipsFarIn(firstStory)
                session.session.placeLeft.value shouldBe PlaceLeft(tales, 10 * MIN)

                session.session.seekTo(TALES_MS)
                testScope.runCurrent()
                session.loaded.phase shouldBe PlayerPhase.Finished
                session.session.seekTo(checkNotNull(session.session.placeLeft.value).positionMs)
                testScope.runCurrent()
                player.positionMs.value shouldBe 10 * MIN
                session.session.playingPart.value
                    ?.entryId shouldBe firstStory
            }
        }

        test("another part ends the offer: the place is not in it") {
            partSpec {
                skipsFarIn(firstStory)
                session.session.partPlay.play(onRecord(lastStory))
                testScope.runCurrent()
                session.session.placeLeft.value
                    .shouldBeNull()
            }
        }

        test("so does going on as the book, whose place would be another one") {
            partSpec {
                skipsFarIn(firstStory)
                session.session.playBook(tales, null)
                testScope.runCurrent()
                session.session.placeLeft.value
                    .shouldBeNull()
            }
        }
    })

/** [id] plays, and the listener jumps from ten minutes into the book to forty. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun JumpRig.skipsFarIn(id: ReadingOrderEntryId) {
    hears(id, to = 10 * MIN)
    session.session.seekTo(40 * MIN)
    testScope.runCurrent()
}
